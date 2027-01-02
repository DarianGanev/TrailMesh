package org.trailmesh.app.maps

import org.trailmesh.app.drawPath
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.location.Location
import android.view.View
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.trailmesh.app.AtlasUi
import org.trailmesh.app.R
import org.trailmesh.app.persistence.StoredReport

/** Main-thread route selection retained independently of any Activity, map or worker. */
internal class FieldRouteSession {
    var stops = emptyList<MountainPlace>()
    var origin: MountainPlace? = null
    var destination: MountainPlace? = null
    var route: HikingRoute? = null
    var resolvedStart: MapPoint? = null
    var maximumGrade = RouteParser.DEFAULT_HIKING_DIFFICULTY
    var gapAccepted = false
    val gapMeters: Int get() {
        val mapped = route?.points?.lastOrNull() ?: return 0
        val pin = destination?.point ?: return 0
        return RouteParser.distance(mapped, pin).roundToInt().takeIf { it > 25 } ?: 0
    }
    var following = false

    fun clear() {
        stops = emptyList()
        origin = null
        destination = null
        route = null
        resolvedStart = null
        maximumGrade = RouteParser.DEFAULT_HIKING_DIFFICULTY
        following = false
    }
}

internal class FieldRoutes(
    internal val activity: Activity,
    private val scope: CoroutineScope,
    private val router: RegionRouter,
    private val session: FieldRouteSession,
    internal val atlas: AtlasUi,
    internal val selectPlace: (String, () -> Unit, (() -> Unit)?, (MountainPlace) -> Unit) -> Unit,
    private val currentLocation: ((MapPoint?) -> Unit) -> Unit,
    private val updateMap: (HikingRoute?, Boolean) -> Unit,
    private val mapGuidance: (String?) -> Unit,
    private val startLocation: () -> Unit,
    private val stopLocation: () -> Unit,
    private val present: (CairnRoutePanel?) -> Unit,
    private val openReports: (HikingRoute, () -> Unit) -> Unit,
    internal val markStops: (List<MountainPlace>) -> Unit,
    internal val framePlan: (List<MapPoint>) -> Unit,
    private val showSaved: () -> Unit,
) {
    private var computing = false
    private var guidanceJob: Job? = null
    private var routeJob: Job? = null
    private var planner: Dialog? = null
    internal data class Draft(
        var start: MountainPlace?,
        var destination: MountainPlace?,
        var grade: Int,
        var resolvedStart: MapPoint? = null,
        val stops: MutableList<MountainPlace> = mutableListOf(),
    ) {
        fun chooseStart(place: MountainPlace?) {
            start = place
            resolvedStart = null
        }
    }
    val following: Boolean get() = session.following
    var centersOnLocation = true
        private set

    private fun toggleCentering() {
        centersOnLocation = !centersOnLocation
        if (centersOnLocation) startLocation()
    }

    fun pauseCentering() {
        if (following) {
            centersOnLocation = false
            followButton?.text = "Follow location"
        }
    }

    private fun startHike() {
        if (session.route == null || following) return
        resetProgress()
        session.following = true
        centersOnLocation = true
        updateGuidance("Waiting for GPS. Follow the highlighted trail.")
        startLocation()
        showActive()
    }

    fun restoreMap() {
        val route = session.route ?: return
        updateMap(route, false)
        if (following) {
            locationPaused()
            showActive()
        } else {
            updateGuidance(null)
            showPreview()
        }
    }

    fun planFromLocation(place: MountainPlace) {
        if (following || showCalculationNotice()) return
        showPlanner(Draft(null, place, -1), editing = false)
    }

    fun open(initialDestination: MountainPlace? = null) {
        if (showCalculationNotice()) return
        when {
            following -> showActive()
            session.route != null -> showPreview()
            else -> showPlanner(Draft(session.origin, initialDestination ?: session.destination, -1), editing = false)
        }
    }

    private fun showCalculationNotice(): Boolean {
        if (!computing) return false
        AlertDialog.Builder(activity).setMessage("Finding a hiking route…").setPositiveButton("Close", null).show()
        return true
    }

    private val plans = SavedPlans(activity.getSharedPreferences("route-bookmark", 0))

    internal data class SavedRow(val title: String, val detail: String, val open: (() -> Unit)?)

    private fun planTitle(plan: SavedPlan, end: MountainPlace?, stops: List<MountainPlace>): String {
        plans.title(plan)?.let { return it }
        if (plan.origin == plan.destination && stops.isNotEmpty()) {
            return stops.first().displayName + if (stops.size == 1) " out and back" else " return"
        }
        return end?.displayName ?: "Saved route"
    }

    fun savedPlans(index: PlaceIndex): List<SavedRow> = plans.all().map { plan ->
        fun resolve(id: String): MountainPlace? {
            index.byId(id)?.let { return it }
            val parts = id.split(':')
            if (parts.size != 3 || parts.first() != "map") return null
            val point = MapPoint(parts[1].toLongOrNull() ?: return null, parts[2].toLongOrNull() ?: return null)
            if (router.coverage.values.none { it.contains(point) }) return null
            return MountainPlace(id, "Map point", emptyList(), "point", point)
        }
        val origin = plan.origin?.let(::resolve)
        val end = resolve(plan.destination)
        val stops = plan.stops.mapNotNull(::resolve)
        if (end == null || plan.origin != null && origin == null || stops.size != plan.stops.size) {
            SavedRow(planTitle(plan, end, stops), "Download the missing map to reopen", null)
        } else {
            val count = when (stops.size) {
                0 -> ""
                1 -> " · 1 stop"
                else -> " · ${stops.size} stops"
            }
            val detail = "From ${origin?.displayName ?: "Current location"} · Grade ${plan.grade}$count"
            SavedRow(planTitle(plan, end, stops), detail) {
                if (!following && !showCalculationNotice()) {
                    compute(Draft(origin, end, plan.grade, stops = stops.toMutableList()), editing = false)
                }
            }
        }
    }

    private var currentPanel: CairnRoutePanel? = null
    private var followButton: android.widget.Button? = null
    private var remainingKm: Double? = null
    private var remainingSeconds: Double? = null
    private var pace = HikingPace()

    private var altitude: Int? = null
    private var instruction: String? = null
    private var matching: Job? = null
    private var currentReports = emptyList<StoredReport>()

    val panelOpen get() = currentPanel != null
    val canSave get() = !session.destination?.id.isNullOrBlank() && session.origin?.id?.isBlank() != true
    private fun currentPlan() = SavedPlan(session.origin?.id, session.stops.map { it.id },
        requireNotNull(session.destination).id, session.maximumGrade)

    val bookmarked get() = canSave && currentPlan() in plans.all()

    private fun nameRoute() {
        if (!canSave) return
        val plan = currentPlan()
        val sheet = atlas.sheet("Name this hike", back = {})
        val inset = (14 * activity.resources.displayMetrics.density).roundToInt()
        val input = android.widget.EditText(activity).apply {
            hint = "Route name"
            setSingleLine()
            setTextColor(atlas.ink)
            setHintTextColor(atlas.muted)
            setPadding(inset, inset, inset, inset)
            background = atlas.surface(atlas.palette.tinted, 14)
            setText(planTitle(plan, session.destination, session.stops))
            filters = arrayOf(android.text.InputFilter.LengthFilter(42))
            selectAll()
        }
        sheet.content(input)
        if (bookmarked) sheet.content(atlas.secondaryButton("Remove saved route", destructive = true) {
            plans.toggle(plan)
            sheet.dialog.dismiss()
            showPreview()
        })
        sheet.footer(atlas.button("Save route", primary = true) {
            plans.save(plan, input.text.toString())
            sheet.dialog.dismiss()
            showPreview()
            showSaved()
        })
        show(sheet)
    }

    fun fit() = updateMap(session.route, true)

    fun closePanel() {
        currentPanel = null
        followButton = null
        matching?.cancel()
        if (!following) end()
        present(null)
        if (following) mapGuidance(instruction)
    }

    fun refreshReports(items: List<StoredReport>) {
        currentReports = items
        val panel = currentPanel ?: return
        val route = session.route ?: return
        matching?.cancel()
        matching = scope.launch {
            val matches = withContext(Dispatchers.Default) {
                items.filter { route.matchPosition(MapPoint(it.latE7, it.lonE7)).distanceM <= 1000 }
            }
            if (panel === currentPanel) panel.reports(matches)
        }
    }

    private fun updateGuidance(text: String?) {
        instruction = text
        if (following) currentPanel?.progress(remainingKm, altitude, remainingSeconds)
        mapGuidance(text)
    }

    private fun panel(buttons: View) {
        val route = session.route ?: return
        val title = planTitle(currentPlan(), session.destination, session.stops)
        val view = CairnRoutePanel(activity, atlas, route, session, { openReports(route) {} },
            title, canSave, bookmarked, ::nameRoute, ::closePanel, {
                (activity as? org.trailmesh.app.MainActivity)?.expandRoute?.invoke()
            }, buttons)
        currentPanel = view
        if (following) view.progress(remainingKm, altitude, remainingSeconds)
        present(view)
        if (following) mapGuidance(instruction)
        refreshReports(currentReports)
    }

    internal fun showPreview() {
        if (session.gapMeters > 0 && !session.gapAccepted) {
            val mapped = session.route?.points?.lastOrNull() ?: return
            val sheet = atlas.sheet("Beyond the trail")
            sheet.note("The mapped route ends " + session.gapMeters +
                " m from your pin. The dashed line shows the gap, not a walkable path.")
            val draw = atlas.secondaryButton("Draw path") {
                sheet.dialog.dismiss()
                end()
                (activity as? org.trailmesh.app.MainActivity)?.drawPath(listOf(mapped))
            }
            val accept = atlas.button("Route to trail", primary = true) {
                session.gapAccepted = true
                sheet.dialog.dismiss()
                showPreview()
            }
            sheet.footer(atlas.mapActions(draw, accept, equal = true))
            sheet.show()
            return
        }
        val edit = atlas.secondaryButton("Edit route") {
            showPlanner(Draft(session.origin, session.destination, session.maximumGrade,
                resolvedStart = session.resolvedStart, stops = session.stops.toMutableList()), editing = true)
        }
        val start = atlas.button("Start hike", primary = true, action = ::startHike).apply {
            val density = resources.displayMetrics.density
            val icon = activity.getDrawable(R.drawable.ic_atlas_locate)?.mutate()
            icon?.setTint(android.graphics.Color.WHITE)
            val size = (19 * density).roundToInt()
            icon?.setBounds(0, 0, size, size)
            setCompoundDrawablesRelative(icon, null, null, null)
            compoundDrawablePadding = (8 * density).roundToInt()
            val inset = (16 * density).roundToInt()
            setPadding(inset, paddingTop, inset, paddingBottom)
        }
        panel(atlas.mapActions(edit, start, gapDp = 8, equal = true))
    }

    private fun showActive() {
        if (!following) return
        val follow = atlas.button(if (centersOnLocation) "Pause centering" else "Follow location", primary = true) {
            toggleCentering()
            followButton?.text = if (centersOnLocation) "Pause centering" else "Follow location"
        }
        followButton = follow
        val finish = atlas.secondaryButton("End hike", destructive = true) {
            val confirm = atlas.sheet("End this hike?", back = {}, translucent = false)
            confirm.note("Your route will stay available on the map.")
            confirm.footer(atlas.mapActions(
                atlas.button("Keep hiking", primary = true) { confirm.dialog.dismiss() },
                atlas.secondaryButton("End hike", destructive = true) {
                    confirm.dialog.dismiss()
                    stopHike()
                    fit()
                    showPreview()
                },
            ))
            show(confirm)
        }
        panel(atlas.mapActions(follow, finish, gapDp = 8, equal = true))
    }

    internal fun show(sheet: AtlasUi.Sheet) {
        planner = sheet.dialog
        sheet.show {
            if (planner === sheet.dialog) {
                planner = null
                markStops(session.stops)
            }
        }
    }

    internal fun compute(draft: Draft, editing: Boolean) {
        val to = draft.destination ?: return
        val from = draft.start
        if (from != null) {
            calculate(from.point, to.point, draft, editing)
            return
        }
        computing = true
        updateGuidance("Finding your location…")
        currentLocation { point ->
            computing = false
            if (point == null) {
                updateGuidance(null)
                showPlanner(draft, editing, "Can’t use your current location here. Choose a starting place.")
            } else calculate(point, to.point, draft, editing)
        }
    }

    private fun calculate(from: MapPoint, to: MapPoint, draft: Draft, editing: Boolean) {
        val points = listOf(from) + draft.stops.map { it.point } + to
        if (points.zipWithNext().any { (a, b) -> a == b }) {
            updateGuidance(null)
            showPlanner(draft, editing, "Choose different places for consecutive stops.")
            return
        }
        computing = true
        updateGuidance("Finding a hiking route…")
        routeJob = scope.launch {
            try {
                val limits = gradeCandidates(draft.grade)
                var resolvedGrade = draft.grade
                val result = limits.firstNotNullOfOrNull { limit ->
                    try {
                        val legs = points.zipWithNext().map { (start, end) ->
                            val pending = router.route(start, end, limit)
                            try {
                                runInterruptible(Dispatchers.IO) { pending.get() }
                            } finally {
                                if (!isActive) pending.cancel(true)
                            }
                        }
                        resolvedGrade = limit
                        withContext(Dispatchers.Default) { joinRoute(legs) }
                    } catch (failure: ExecutionException) {
                        if ((failure.cause as? MapFailure)?.reason != MapError.NO_ROUTE) throw failure
                        null
                    }
                } ?: throw MapFailure(MapError.NO_ROUTE)
                session.stops = draft.stops.toList()
                session.origin = draft.start
                session.destination = draft.destination
                session.maximumGrade = resolvedGrade
                resetProgress()
                session.gapAccepted = false
                session.route = result
                session.resolvedStart = from
                updateMap(result, true)
                updateGuidance(null)
                showPreview()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val cause = (error as? ExecutionException)?.cause ?: error
                val reason = (cause as? MapFailure)?.reason
                updateGuidance(null)
                val message = when (reason) {
                    MapError.NO_ROUTE -> if (draft.grade == -1) "No mapped route connects these places." else "No route at grade ${draft.grade}. Check the endpoints and trail grade."
                    MapError.OUTSIDE_COVERAGE -> "These points need connected downloaded trails. Online map coverage alone cannot provide a hiking route."
                    else -> "Could not calculate an offline route. Try again."
                }
                showPlanner(draft, editing, message)
            } finally {
                computing = false
            }
        }
    }

    private fun resetProgress() {
        pace = HikingPace()
        remainingKm = null
        remainingSeconds = null
        altitude = null
    }

    fun locationUnavailable() {
        resetProgress()
        guidanceJob?.cancel()
        if (following) {
            updateGuidance("Location unavailable · Follow the highlighted trail")
        }
    }

    fun locationPaused() {
        guidanceJob?.cancel()
        if (following) {
            resetProgress()
            updateGuidance("Waiting for GPS · Follow the highlighted trail")
        }
    }

    fun onLocation(fix: Location) {
        val current = session.route ?: return
        if (!following || guidanceJob?.isActive == true) return
        if (fix.accuracy > 60f) {
            resetProgress()
            updateGuidance("GPS is imprecise · Follow the highlighted trail")
            return
        }
        guidanceJob = scope.launch {
            val point = fix.mapPoint()
            val match = withContext(Dispatchers.Default) { current.matchPosition(point) }
            if (session.route !== current || !following) return@launch
            if (match.distanceM > maxOf(35.0, fix.accuracy.toDouble())) {
                resetProgress()
                updateGuidance("Off the highlighted trail · Check the map")
                return@launch
            }
            altitude = if (fix.hasAltitude()) fix.altitude.roundToInt() else null
            val kmLeft = run {
                val index = match.shapePosition.toInt().coerceAtMost(current.points.lastIndex - 1)
                var meters = (1 - (match.shapePosition - index)) * RouteParser.distance(current.points[index], current.points[index + 1])
                for (j in index + 1 until current.points.lastIndex) meters += RouteParser.distance(current.points[j], current.points[j + 1])
                meters / 1000
            }
            remainingKm = kmLeft
            remainingSeconds = pace.estimate(
                fix.elapsedRealtimeNanos / 1e9, kmLeft, current.remainingSeconds(kmLeft)
            )
            val lastPoint = current.points.last()
            when {
                RouteParser.distance(point, lastPoint) <= maxOf(15.0, fix.accuracy.toDouble()) &&
                    match.shapePosition >= current.points.lastIndex - 1 ->
                    updateGuidance("Near your destination")
                else -> {
                    val instruction = current.instructionsAt(match.shapePosition)
                    updateGuidance(instruction ?: "Follow the highlighted trail")
                }
            }
        }
    }

    private fun stopHike() {
        guidanceJob?.cancel()
        session.following = false
        resetProgress()
        centersOnLocation = true
        stopLocation()
        updateGuidance(null)
    }

    private fun end() {
        stopHike()
        session.route = null
        session.resolvedStart = null
        updateMap(null, false)
        updateGuidance(null)
    }

    fun close(): Future<*> {
        planner?.dismiss()
        matching?.cancel()
        routeJob?.cancel()
        guidanceJob?.cancel()
        return router.closeAsync()
    }
}

internal fun gradeCandidates(limit: Int): IntRange = if (limit == -1) 1..6 else limit..limit
