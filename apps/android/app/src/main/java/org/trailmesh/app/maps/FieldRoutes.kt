package org.trailmesh.app.maps

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.location.Location
import android.view.View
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
import org.trailmesh.app.persistence.StoredReport
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import kotlin.math.roundToInt

/** Main-thread route selection retained independently of any Activity, map or worker. */
internal class FieldRouteSession {
    var stops = emptyList<MountainPlace>()
    var origin: MountainPlace? = null
    var destination: MountainPlace? = null
    var route: HikingRoute? = null
    var resolvedStart: MapPoint? = null
    var maximumGrade = RouteParser.DEFAULT_HIKING_DIFFICULTY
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
    private val activity: Activity,
    private val scope: CoroutineScope,
    private val router: RegionRouter,
    private val session: FieldRouteSession,
    private val atlas: AtlasUi,
    private val selectPlace: (String, () -> Unit, (() -> Unit)?, (MountainPlace) -> Unit) -> Unit,
    private val currentLocation: ((MapPoint?) -> Unit) -> Unit,
    private val updateMap: (HikingRoute?, Boolean) -> Unit,
    private val mapGuidance: (String?) -> Unit,
    private val startLocation: () -> Unit,
    private val stopLocation: () -> Unit,
    private val present: (CairnRoutePanel?) -> Unit,
    private val openReports: (HikingRoute, () -> Unit) -> Unit,
    private val markStops: (List<MountainPlace>) -> Unit,
    private val framePlan: (List<MapPoint>) -> Unit,
    private val showSaved: () -> Unit,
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
        markStops(draft.stops)
        val back: (() -> Unit)? = if (editing) ({ showPreview() }) else null
        val sheet = atlas.sheet(if (editing) "Edit route" else "Plan a hike", back = back)
        val scale = activity.resources.displayMetrics.density
        fun dp(value: Int) = (value * scale).roundToInt()
        val fields = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val endpoints = LinearLayout(activity).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            background = atlas.surface(atlas.palette.tinted, 20)
            setPadding(0, 0, dp(12), 0)
            addView(fields, LinearLayout.LayoutParams(0, -2, 1f))
        }
        fun endpoint(label: String, value: String, icon: Int, action: () -> Unit) {
            val row = sheet.choiceControl(label, value, icon, endpoint = true, action = action)
            row.minimumHeight = dp(58)
            fields.addView(row, -1, -2)
        }
        endpoint("Start", draft.start?.displayName ?: "Current location", R.drawable.cairn_origin) {
            sheet.dialog.dismiss()
            selectPlace("Choose a start", { showPlanner(draft, editing) }, {
                draft.chooseStart(null)
                showPlanner(draft, editing)
            }) { place ->
                draft.chooseStart(place)
                showPlanner(draft, editing)
            }
        }
        fields.addView(View(activity).apply { setBackgroundColor(atlas.line) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart = dp(50) })
        fun pickStop(index: Int) {
            selectPlace("Choose a stop", { showPlanner(draft, editing) }, null) { place ->
                if (index == draft.stops.size) draft.stops.add(place) else draft.stops[index] = place
                showPlanner(draft, editing)
            }
        }
        fun editStops() {
            val options = atlas.sheet("Route stops", back = { showPlanner(draft, editing) })
            fun done() {
                options.dialog.dismiss()
                showPlanner(draft, editing)
            }
            fun update() {
                options.dialog.dismiss()
                if (draft.stops.isEmpty()) showPlanner(draft, editing) else editStops()
            }
            markStops(draft.stops)
            draft.stops.forEachIndexed { index, place ->
                val row = LinearLayout(activity).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
                val badge = atlas.text((index + 1).toString(), 13f, android.graphics.Color.WHITE, true).apply {
                    gravity = android.view.Gravity.CENTER
                    background = atlas.surface(atlas.action, 12)
                }
                row.addView(badge, dp(24), dp(24))
                row.addView(atlas.button(place.displayName) {
                    options.dialog.dismiss()
                    pickStop(index)
                }.apply { gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL },
                    LinearLayout.LayoutParams(0, -2, 1f))
                fun control(title: String, rotation: Float, change: () -> Unit) {
                    row.addView(android.widget.ImageButton(activity).apply {
                        contentDescription = title
                        background = atlas.surface(atlas.palette.tinted, 22)
                        setImageResource(if (rotation == 0f) R.drawable.ic_map_close else R.drawable.ic_atlas_back)
                        setColorFilter(atlas.ink)
                        this.rotation = rotation
                        setOnClickListener { change(); update() }
                    }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(4) })
                }
                if (index > 0) control("Move up", 90f) { java.util.Collections.swap(draft.stops, index, index - 1) }
                if (index < draft.stops.lastIndex) control("Move down", -90f) { java.util.Collections.swap(draft.stops, index, index + 1) }
                control("Remove stop", 0f) { draft.stops.removeAt(index) }
                options.content(row)
            }
            options.content(atlas.button("+  Add stop") {
                options.dialog.dismiss()
                pickStop(draft.stops.size)
            }.apply { setTextColor(atlas.action); gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL })
            options.footer(atlas.button("Done", primary = true, action = ::done))
            show(options)
        }
        if (draft.stops.isNotEmpty()) {
            val count = if (draft.stops.size == 1) "1 stop" else "${draft.stops.size} stops"
            val summary = draft.stops.take(2).joinToString(" · ") { it.displayName } +
                if (draft.stops.size > 2) " …" else ""
            val row = sheet.choiceControl(count, summary, R.drawable.ic_atlas_route,
                emphasizeLabel = true, endpoint = true) {
                sheet.dialog.dismiss()
                editStops()
            } as LinearLayout
            row.minimumHeight = dp(58)
            row.addView(chevron())
            fields.addView(row, -1, -2)
            fields.addView(View(activity).apply { setBackgroundColor(atlas.line) }, -1, dp(1))
        }
        endpoint("Destination", draft.destination?.displayName ?: "Choose a destination", R.drawable.cairn_flag) {
            sheet.dialog.dismiss()
            selectPlace("Choose a destination", { showPlanner(draft, editing) }, null) { place ->
                draft.destination = place
                showPlanner(draft, editing)
            }
        }
        val start = draft.start ?: draft.resolvedStart?.let {
            MountainPlace("", "Previous start", emptyList(), "point", it)
        }
        val destination = draft.destination
        if (start != null && destination != null && (start.point != destination.point || draft.stops.isNotEmpty())) {
            endpoints.addView(android.widget.ImageButton(activity).apply {
                contentDescription = "Reverse direction"
                background = atlas.surface(atlas.paper, 24)
                setImageResource(R.drawable.cairn_reverse)
                setColorFilter(if (atlas.dark) atlas.ink else atlas.action)
                setOnClickListener {
                    sheet.dialog.dismiss()
                    draft.chooseStart(destination)
                    draft.stops.reverse()
                    draft.destination = start
                    showPlanner(draft, editing)
                }
            }, dp(48), dp(48))
        }
        sheet.content(endpoints)
        if (destination != null) {
            sheet.content(atlas.button("+  Add stop") {
                sheet.dialog.dismiss()
                pickStop(draft.stops.size)
            }.apply {
                gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                setTextColor(if (atlas.dark) atlas.ink else atlas.action)
                minimumHeight = dp(44)
                setPadding(0, 0, 0, 0)
            }, top = 0)
        }
        val gradeBar = LinearLayout(activity).apply {
            background = atlas.surface(atlas.palette.tinted, 30)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val grades = if (draft.grade == 0) 0..6 else 1..6
        val gradeHint = atlas.text("", 14f, atlas.muted)
        val arrow = chevron()
        val gradeRow = LinearLayout(activity).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            minimumHeight = dp(58)
            addView(android.widget.ImageView(activity).apply {
                setImageResource(R.drawable.cairn_mountain)
                setColorFilter(if (atlas.dark) atlas.ink else atlas.action)
            }, dp(22), dp(22))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(atlas.text("Maximum trail grade", 16f, bold = true))
                addView(gradeHint)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
            addView(arrow)
            setOnClickListener {
                gradeBar.visibility = if (gradeBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                arrow.rotation = if (gradeBar.visibility == View.VISIBLE) 90f else -90f
            }
        }
        fun selectGrade(grade: Int) {
            draft.grade = grade
            gradeBar.visibility = View.GONE
            arrow.rotation = -90f
            gradeHint.text = "Grade $grade · " + listOf("Ungraded", "Easy paths", "Mountain paths", "Demanding mountain paths",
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
        sheet.content(gradeRow, top = 0)
        sheet.content(gradeBar, top = 0)
        val places = listOfNotNull(draft.start) + draft.stops + listOfNotNull(destination)
        if (destination != null && places.size > 1) {
            framePlan(places.map { it.point })
        }
        val samePlace = places.zipWithNext().any { (a, b) -> a.point == b.point }
        if (samePlace) sheet.note("Choose different places for consecutive stops.")
        else notice?.let(sheet::note)
        sheet.footer(atlas.button(if (editing) "Show preview" else "Preview route", primary = true) {
            sheet.dialog.dismiss()
            compute(draft, editing)
        }.apply {
            isEnabled = destination != null && !samePlace
            val symbol = activity.getDrawable(R.drawable.ic_atlas_route)?.mutate()
            symbol?.setTint(currentTextColor)
            symbol?.setBounds(0, 0, dp(20), dp(20))
            compoundDrawablePadding = dp(8)
            setCompoundDrawablesRelative(symbol, null, null, null)
            addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
                val inset = ((right - left - paint.measureText(text.toString()) - dp(28)) / 2).toInt()
                    .coerceAtLeast(dp(12))
                if (paddingLeft != inset) setPadding(inset, paddingTop, inset, paddingBottom)
            }
        })
        show(sheet)
    }

    private fun chevron() = android.widget.ImageView(activity).apply {
        setImageResource(R.drawable.ic_atlas_back)
        setColorFilter(atlas.action)
        rotation = -90f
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
        present(null)
        if (following) mapGuidance(instruction) else end()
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
            title, canSave, bookmarked, ::nameRoute, ::closePanel, buttons)
        currentPanel = view
        if (following) view.progress(remainingKm, altitude, remainingSeconds)
        present(view)
        if (following) mapGuidance(instruction)
        refreshReports(currentReports)
    }

    private fun showPreview() {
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

    private fun show(sheet: AtlasUi.Sheet) {
        planner = sheet.dialog
        sheet.show {
            if (planner === sheet.dialog) {
                planner = null
                markStops(session.stops)
            }
        }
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
                val legs = points.zipWithNext().map { (start, end) ->
                    val pending = router.route(start, end, draft.grade)
                    try {
                        runInterruptible(Dispatchers.IO) { pending.get() }
                    } finally {
                        if (!isActive) pending.cancel(true)
                    }
                }
                val result = withContext(Dispatchers.Default) { joinRoute(legs) }
                    ?: throw MapFailure(MapError.NO_ROUTE)
                session.stops = draft.stops.toList()
                session.origin = draft.start
                session.destination = draft.destination
                session.maximumGrade = draft.grade
                resetProgress()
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
                    MapError.OUTSIDE_COVERAGE -> "Download the maps for both places, including Rila between Pirin and Vitosha."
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
