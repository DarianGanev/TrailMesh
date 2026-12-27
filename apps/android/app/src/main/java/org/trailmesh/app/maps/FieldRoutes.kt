package org.trailmesh.app.maps

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.location.Location
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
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
import java.text.NumberFormat
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import kotlin.math.roundToInt

/** Main-thread route selection retained independently of any Activity, map or worker. */
internal class FieldRouteSession {
    var origin: MountainPlace? = null
    var destination: MountainPlace? = null
    var route: HikingRoute? = null
    var resolvedStart: MapPoint? = null
    var maximumGrade = RouteParser.DEFAULT_HIKING_DIFFICULTY
    var following = false

    fun clear() {
        origin = null
        destination = null
        route = null
        resolvedStart = null
        maximumGrade = RouteParser.DEFAULT_HIKING_DIFFICULTY
        following = false
    }
}

internal class FieldRoutes(
    private val activity: Activity,
    private val scope: CoroutineScope,
    private val router: RegionRouter,
    private val session: FieldRouteSession,
    private val atlas: AtlasUi,
    private val selectPlace: (String, () -> Unit, (MountainPlace) -> Unit) -> Unit,
    private val currentLocation: ((MapPoint?) -> Unit) -> Unit,
    private val updateMap: (HikingRoute?, Boolean) -> Unit,
    private val updateGuidance: (String?) -> Unit,
    private val startLocation: () -> Unit,
    private val stopLocation: () -> Unit,
    private val openLocationSettings: () -> Unit,
    private val openReports: (HikingRoute, () -> Unit) -> Unit,
    private val leaveReport: () -> Unit,
) {
    private var computing = false
    private var guidanceJob: Job? = null
    private var routeJob: Job? = null
    private var planner: Dialog? = null
    private data class Draft(
        var start: MountainPlace?,
        var destination: MountainPlace?,
        var grade: Int,
        var resolvedStart: MapPoint? = null,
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
        if (following) centersOnLocation = false
    }

    private fun startHike() {
        if (session.route == null || following) return
        progressText = NO_PROGRESS
        session.following = true
        centersOnLocation = true
        updateGuidance("Waiting for GPS. Follow the highlighted trail.")
        startLocation()
        showActive()
    }

    fun restoreMap() {
        val route = session.route ?: return
        updateMap(route, false)
        if (following) locationPaused()
        else updateGuidance(null)
    }

    fun planFromLocation(place: MountainPlace) {
        if (following || showCalculationNotice()) return
        showPlanner(Draft(null, place, session.maximumGrade), editing = false)
    }

    fun open(initialDestination: MountainPlace? = null) {
        if (showCalculationNotice()) return
        when {
            following -> showActive()
            session.route != null -> showPreview()
            else -> showPlanner(Draft(session.origin, initialDestination ?: session.destination, session.maximumGrade), editing = false)
        }
    }

    private fun showCalculationNotice(): Boolean {
        if (!computing) return false
        AlertDialog.Builder(activity).setMessage("Finding a hiking route…").setPositiveButton("Close", null).show()
        return true
    }

    private fun showPlanner(draft: Draft, editing: Boolean, notice: String? = null) {
        val back: (() -> Unit)? = if (editing) ({ showPreview() }) else null
        val sheet = atlas.sheet(if (editing) "Edit route" else "Plan a hike", back = back)
        sheet.choice("Start", draft.start?.displayName ?: "Current location", R.drawable.ic_atlas_locate) {
            sheet.dialog.dismiss()
            val start = atlas.sheet("Choose a start", back = { showPlanner(draft, editing) })
            start.setting("Use current location", icon = R.drawable.ic_atlas_locate) {
                start.dialog.dismiss()
                draft.chooseStart(null)
                showPlanner(draft, editing)
            }
            start.row("Find a place") {
                start.dialog.dismiss()
                selectPlace("Choose a start", { showPlanner(draft, editing) }) { place ->
                    draft.chooseStart(place)
                    showPlanner(draft, editing)
                }
            }
            show(start)
        }
        sheet.choice("Destination", draft.destination?.displayName ?: "Choose a destination", R.drawable.ic_map_peak) {
            sheet.dialog.dismiss()
            selectPlace("Choose a destination", { showPlanner(draft, editing) }) { place ->
                draft.destination = place
                showPlanner(draft, editing)
            }
        }
        sheet.section("Maximum trail grade")
        val scale = activity.resources.displayMetrics.density
        val gradeBar = LinearLayout(activity).apply {
            background = atlas.surface(atlas.palette.tinted, 30)
            setPadding(3, 3, 3, 3)
        }
        val grades = if (draft.grade == 0) 0..6 else 1..6
        val gradeHint = atlas.text("", 14f, atlas.muted)
        fun selectGrade(grade: Int) {
            draft.grade = grade
            gradeHint.text = listOf("Ungraded", "Easy paths", "Mountain paths", "Demanding mountain paths",
                "Alpine trails", "Demanding alpine trails", "Difficult alpine trails")[grade]
            for (index in 0 until gradeBar.childCount) {
                val button = gradeBar.getChildAt(index) as android.widget.Button
                val selected = grade == index + grades.first
                button.isSelected = selected
                button.setTextColor(if (selected) android.graphics.Color.WHITE else atlas.ink)
                button.background = if (selected) atlas.surface(atlas.action, 24) else null
            }
        }
        for (grade in grades) {
            val button = atlas.button(grade.toString()) { selectGrade(grade) }
            button.setPadding(0, 0, 0, 0)
            button.contentDescription = "Grade $grade"
            gradeBar.addView(button, LinearLayout.LayoutParams(0, (46 * scale).toInt(), 1f))
        }
        selectGrade(draft.grade)
        sheet.content(gradeBar)
        sheet.content(gradeHint)
        val start = draft.start ?: draft.resolvedStart?.let {
            MountainPlace("", "Previous start", emptyList(), "point", it)
        }
        val destination = draft.destination
        if (start != null && destination != null && start.point != destination.point) {
            sheet.row("Reverse direction") {
                sheet.dialog.dismiss()
                draft.chooseStart(destination)
                draft.destination = start
                showPlanner(draft, editing)
            }
        }
        val samePlace = draft.start?.point?.let { it == destination?.point } == true
        if (samePlace) sheet.note("Choose a different start and destination.")
        else notice?.let(sheet::note)
        sheet.footer(atlas.button(if (editing) "Show preview" else "Preview route", primary = true) {
            sheet.dialog.dismiss()
            compute(draft, editing)
        }.apply { isEnabled = destination != null && !samePlace })
        show(sheet)
    }

    private val savedRoute = activity.getSharedPreferences("route-bookmark", 0)

    fun savedPlan(index: PlaceIndex): Pair<String, () -> Unit>? {
        val destination = index.byId(savedRoute.getString("destination", null) ?: return null) ?: return null
        val origin = savedRoute.getString("origin", null)?.let { index.byId(it) ?: return null }
        val grade = savedRoute.getInt("grade", RouteParser.DEFAULT_HIKING_DIFFICULTY)
        return destination.displayName to {
            if (!following) showPlanner(Draft(origin, destination, grade), editing = false)
        }
    }

    private fun showPreview(expanded: Boolean = false) {
        val route = session.route ?: return
        val sheet = atlas.sheet(session.destination?.displayName ?: "Route preview", translucent = false)
        val destination = session.destination
        val canSave = destination != null && destination.id.isNotBlank() && session.origin?.id?.isBlank() != true
        if (canSave) {
            val saved = savedRoute.getString("destination", null) == destination.id &&
                savedRoute.getString("origin", null) == session.origin?.id &&
                savedRoute.getInt("grade", -1) == session.maximumGrade
            sheet.mapHeader(saved, clearRoute = ::end) { selected ->
                val change = savedRoute.edit().clear()
                if (selected) change.putString("destination", destination.id).putString("origin", session.origin?.id)
                    .putInt("grade", session.maximumGrade)
                change.apply()
            }
        }
        val thumbnail = when (destination?.id) {
            "node/274078291" -> R.drawable.malyovitsa_peak
            "way/91744897" -> R.drawable.hut_malyovitsa_autumn
            else -> null
        }
        sheet.routeHeading(session.origin?.displayName ?: "Current location", thumbnail)
        val numbers = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
        val minutes = (route.seconds / 60).roundToInt().coerceAtLeast(1)
        val duration = listOfNotNull(
            (minutes / 60).takeIf { it > 0 }?.let { "$it hr" },
            (minutes % 60).takeIf { it > 0 }?.let { "$it min" },
        ).joinToString(" ")
        val climb = route.elevation.zipWithNext().sumOf { (a, b) -> (b - a).coerceAtLeast(0.0) }
        sheet.content(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            val metrics = listOf(
                "Distance" to "${numbers.format(route.distanceKm)} km",
                "Est. time" to duration,
                "Ascent" to if (route.elevation.isEmpty()) "—" else "${climb.roundToInt()} m",
            )
            for ((label, value) in metrics) {
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(atlas.text(value, 22f, atlas.ink, bold = true))
                    addView(atlas.text(label, 13f, atlas.muted))
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        })
        sheet.content(atlas.detailRow(
            title = if (route.elevation.size > 1) "Elevation" else "Route",
            detail = if (expanded) "Show less" else "Details",
        ) {
            sheet.dialog.dismiss()
            showPreview(!expanded)
        })
        if (route.elevation.size > 1) {
            sheet.content(elevationProfile(route.elevation))
            if (expanded) {
                val descent = route.elevation.zipWithNext().sumOf { (a, b) -> (a - b).coerceAtLeast(0.0) }
                sheet.note("Descent: ${descent.roundToInt()} m")
            }
        } else if (expanded) {
            sheet.note("An elevation profile isn’t available for this route.")
        }
        sheet.setting("Reports along the route", icon = R.drawable.ic_atlas_reports) {
            sheet.dialog.dismiss()
            openReports(route) { showPreview(expanded) }
        }
        sheet.footer(atlas.mapActions(
            atlas.secondaryButton("Edit route") {
                sheet.dialog.dismiss()
                showPlanner(
                    Draft(session.origin, session.destination, session.maximumGrade, resolvedStart = session.resolvedStart),
                    editing = true,
                )
            },
            atlas.button("Start hike", primary = true) {
                sheet.dialog.dismiss()
                startHike()
            },
        ))
        if (!canSave) {
            sheet.row("Clear route") {
                sheet.dialog.dismiss()
                end()
            }
        }
        show(sheet)
    }

    private companion object { const val NO_PROGRESS = "Remaining distance  —" }

    private var activeProgress: android.widget.TextView? = null
    private var progressText = NO_PROGRESS
        set(value) {
            field = value
            activeProgress?.text = value
        }

    private fun showActive() {
        val route = session.route?.takeIf { following } ?: return
        val sheet = atlas.sheet(session.destination?.displayName ?: "Active hike", translucent = false)
        sheet.note("Active hike")
        activeProgress = atlas.text(progressText, 17f, atlas.ink, bold = true).also { sheet.content(it) }
        if (route.elevation.size > 1) sheet.content(elevationProfile(route.elevation))
        sheet.setting("Reports along the route", icon = R.drawable.ic_atlas_reports) {
            sheet.dialog.dismiss()
            openReports(route) { showActive() }
        }
        sheet.setting("Leave a report", icon = R.drawable.ic_atlas_reports) {
            sheet.dialog.dismiss()
            leaveReport()
        }
        sheet.row("Location settings") {
            sheet.dialog.dismiss()
            openLocationSettings()
        }
        sheet.footer(atlas.mapActions(
            atlas.button(if (centersOnLocation) "Pause centering" else "Follow location", primary = true) {
                toggleCentering()
                sheet.dialog.dismiss()
                showActive()
            },
            atlas.secondaryButton("End hike", destructive = true) {
                sheet.dialog.dismiss()
                val confirm = atlas.sheet("End this hike?", back = { showActive() }, translucent = false)
                confirm.note("You’ll return to the route preview.")
                confirm.footer(atlas.button("End hike", primary = true) {
                    confirm.dialog.dismiss()
                    stopHike()
                    showPreview()
                })
                show(confirm)
            },
        ))
        planner = sheet.dialog
        sheet.show {
            if (planner === sheet.dialog) planner = null
            if (activeProgress?.isAttachedToWindow != true) activeProgress = null
        }
        sheet.dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    }

    private fun elevationProfile(values: List<Double>) = object : View(activity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()

        init {
            minimumHeight = (84 * resources.displayMetrics.density).toInt()
            contentDescription = "Elevation profile, ${values.first().roundToInt()} to ${values.last().roundToInt()} metres"
        }

        override fun onDraw(canvas: Canvas) {
            val low = values.minOrNull() ?: return
            val range = ((values.maxOrNull() ?: low) - low).coerceAtLeast(1.0)
            val pad = 8 * resources.displayMetrics.density
            val plotWidth = (width - 2 * pad).coerceAtLeast(0f)
            val plotHeight = (height - 2 * pad).coerceAtLeast(0f)
            path.reset()
            values.forEachIndexed { index, value ->
                val x = pad + plotWidth * index / values.lastIndex
                val y = pad + plotHeight * (1 - (value - low) / range).toFloat()
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            paint.color = atlas.action
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * resources.displayMetrics.density
            canvas.drawPath(path, paint)
            path.lineTo(width - pad, height - pad)
            path.lineTo(pad, height - pad)
            path.close()
            paint.style = Paint.Style.FILL
            paint.alpha = 35
            canvas.drawPath(path, paint)
        }
    }

    private fun show(sheet: AtlasUi.Sheet) {
        planner = sheet.dialog
        sheet.show { if (planner === sheet.dialog) planner = null }
    }

    private fun compute(draft: Draft, editing: Boolean) {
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
        if (from == to) {
            updateGuidance(null)
            showPlanner(draft, editing, "Choose a different start and destination.")
            return
        }
        computing = true
        updateGuidance("Finding a hiking route…")
        routeJob = scope.launch {
            try {
                val pending = router.route(from, to, draft.grade)
                val result = try {
                    runInterruptible(Dispatchers.IO) { pending.get() }
                } finally {
                    if (!isActive) pending.cancel(true)
                }
                session.origin = draft.start
                session.destination = draft.destination
                session.maximumGrade = draft.grade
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
                    MapError.NO_ROUTE -> "No route at grade ${draft.grade}. Check the endpoints and trail grade."
                    MapError.OUTSIDE_COVERAGE -> "Both places need to be inside the offline map."
                    else -> "Could not calculate an offline route. Try again."
                }
                showPlanner(draft, editing, message)
            } finally {
                computing = false
            }
        }
    }

    fun locationUnavailable() {
        progressText = NO_PROGRESS
        guidanceJob?.cancel()
        if (following) {
            updateGuidance("Location unavailable · Follow the highlighted trail")
        }
    }

    fun locationPaused() {
        guidanceJob?.cancel()
        if (following) {
            progressText = NO_PROGRESS
            updateGuidance("Waiting for GPS · Follow the highlighted trail")
        }
    }

    fun onLocation(fix: Location) {
        val current = session.route ?: return
        if (!following || guidanceJob?.isActive == true) return
        if (fix.accuracy > 60f) {
            progressText = NO_PROGRESS
            updateGuidance("GPS is imprecise · Follow the highlighted trail")
            return
        }
        guidanceJob = scope.launch {
            val point = fix.mapPoint()
            val match = withContext(Dispatchers.Default) { current.matchPosition(point) }
            if (session.route !== current || !following) return@launch
            if (match.distanceM > maxOf(35.0, fix.accuracy.toDouble())) {
                progressText = "Off route"
                updateGuidance("Off the highlighted trail · Check the map")
                return@launch
            }
            progressText = run {
                val index = match.shapePosition.toInt().coerceAtMost(current.points.lastIndex - 1)
                var meters = (1 - (match.shapePosition - index)) * RouteParser.distance(current.points[index], current.points[index + 1])
                for (j in index + 1 until current.points.lastIndex) meters += RouteParser.distance(current.points[j], current.points[j + 1])
                "%.1f km remaining".format(meters / 1000) + if (fix.hasAltitude()) "   ·   ${fix.altitude.roundToInt()} m" else ""
            }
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
        routeJob?.cancel()
        guidanceJob?.cancel()
        return router.closeAsync()
    }
}
