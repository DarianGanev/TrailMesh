package org.trailmesh.app.maps

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.location.Location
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
    var maximumGrade = RouteParser.DEFAULT_HIKING_DIFFICULTY
    var following = false

    fun clear() {
        origin = null
        destination = null
        route = null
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
    private val selectPlace: ((MountainPlace) -> Unit) -> Unit,
    private val currentLocation: ((MapPoint?) -> Unit) -> Unit,
    private val updateMap: (HikingRoute?, Boolean) -> Unit,
    private val updateGuidance: (String?) -> Unit,
    private val startLocation: () -> Unit,
    private val stopLocation: () -> Unit,
    private val openLocationSettings: () -> Unit,
) {
    private var computing = false
    private var guidanceJob: Job? = null
    private var routeJob: Job? = null
    private var planner: Dialog? = null
    private var waitingForLocation = false
    private var plannerNotice: String? = null
    val following: Boolean get() = session.following
    var centersOnLocation = true
        private set

    fun toggleCentering() {
        centersOnLocation = !centersOnLocation
        if (centersOnLocation) startLocation()
    }

    fun startHike() {
        if (session.route == null || following) return
        session.following = true
        centersOnLocation = true
        waitingForLocation = false
        updateGuidance("Waiting for GPS. Follow the highlighted trail.")
        startLocation()
    }

    fun restoreMap() {
        val route = session.route ?: return
        updateMap(route, false)
        if (following) locationPaused()
        else updateGuidance(null)
    }

    fun planFromLocation(place: MountainPlace): Boolean {
        if (following || computing) return false
        session.origin = null
        session.destination = place
        resetPreview()
        return true
    }

    fun open(initialDestination: MountainPlace? = null) {
        if (computing) {
            AlertDialog.Builder(activity).setMessage("Finding a hiking route...").setPositiveButton("Close", null).show()
            return
        }
        if (following) {
            val controls = AlertDialog.Builder(activity)
                .setTitle("Hike to ${session.destination?.name}")
                .setMessage(if (waitingForLocation) "Allow location in Settings or follow the highlighted trail."
                    else "The route stays on this phone.")
                .setPositiveButton("End guidance") { _, _ -> end() }
                .setNegativeButton("Keep hiking", null)
            if (waitingForLocation) controls.setNeutralButton("Location settings") { _, _ -> openLocationSettings() }
            controls.show()
            return
        }
        if (session.destination == null) session.destination = initialDestination
        val sheet = atlas.sheet("Plan a hike")
        sheet.choice("Start", session.origin?.name ?: "Current location", R.drawable.ic_atlas_locate) {
            sheet.dialog.dismiss()
            showStartPicker()
        }
        sheet.choice("Destination", session.destination?.name ?: "Choose a destination", R.drawable.ic_map_peak) {
            sheet.dialog.dismiss()
            selectPlace { place ->
                session.destination = place
                resetPreview()
            }
        }
        sheet.setting("Maximum trail grade", "Grade ${session.maximumGrade}", R.drawable.ic_map_peak) {
            sheet.dialog.dismiss()
            showGradePicker()
        }
        val current = session.route
        if (current != null) {
            val minutes = (current.seconds / 60).roundToInt().coerceAtLeast(1)
            val distance = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
            sheet.note("${distance.format(current.distanceKm)} km. About $minutes min.")
            sheet.primary("Start guidance") {
                sheet.dialog.dismiss()
                startHike()
            }
            sheet.row("Clear route") {
                sheet.dialog.dismiss()
                end()
            }
        } else {
            plannerNotice?.let(sheet::note)
            sheet.footer(atlas.button("Find a trail route", primary = true) {
                sheet.dialog.dismiss()
                compute()
            }.apply { isEnabled = session.destination != null })
        }
        planner = sheet.dialog
        sheet.show()
    }

    private fun showStartPicker() {
        val sheet = atlas.sheet("Choose a start", 0.39f, back = { open() })
        sheet.setting("Use current location", icon = R.drawable.ic_atlas_locate) {
            sheet.dialog.dismiss()
            session.origin = null
            resetPreview()
        }
        sheet.row("Find a place") {
            sheet.dialog.dismiss()
            selectPlace { place ->
                session.origin = place
                resetPreview()
            }
        }
        planner = sheet.dialog
        sheet.show()
    }

    private fun showGradePicker() {
        val sheet = atlas.sheet("Maximum trail grade", back = { open() })
        for (grade in 0..6) {
            val selected = grade == session.maximumGrade
            val icon = if (selected) {
                android.R.drawable.checkbox_on_background
            } else {
                android.R.drawable.checkbox_off_background
            }
            sheet.setting("Grade $grade", detail = if (selected) "Selected" else null, icon = icon) {
                session.maximumGrade = grade
                sheet.dialog.dismiss()
                resetPreview()
            }
        }
        sheet.show()
    }

    private fun resetPreview() {
        plannerNotice = null
        session.route = null
        updateMap(null, false)
        updateGuidance(null)
        open()
    }

    private fun compute() {
        val to = session.destination ?: return
        val from = session.origin
        plannerNotice = null
        if (from == null) {
            computing = true
            updateGuidance("Finding your location…")
            currentLocation { point ->
                computing = false
                if (point == null) {
                    updateGuidance(null)
                    plannerNotice = "Can’t use your current location here. Choose a starting place."
                    open()
                } else calculate(point, to.point)
            }
            return
        }
        calculate(from.point, to.point)
    }

    private fun calculate(from: MapPoint, to: MapPoint) {
        if (from == to) {
            updateGuidance(null)
            plannerNotice = "Choose a different start and destination."
            open()
            return
        }
        computing = true
        updateGuidance("Finding a hiking route...")
        routeJob = scope.launch {
            try {
                val pending = router.route(from, to, session.maximumGrade)
                val result = try {
                    runInterruptible(Dispatchers.IO) { pending.get() }
                } finally {
                    if (!isActive) pending.cancel(true)
                }
                session.route = result
                updateMap(result, true)
                updateGuidance(null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val cause = (error as? ExecutionException)?.cause ?: error
                val reason = (cause as? MapFailure)?.reason
                updateGuidance(when (reason) {
                    MapError.NO_ROUTE -> "No route at grade ${session.maximumGrade}. Check the endpoints and trail grade."
                    MapError.OUTSIDE_COVERAGE -> "Both places need to be inside the offline map."
                    else -> "Could not calculate an offline route. Try again."
                })
            } finally {
                computing = false
            }
        }
    }

    fun locationUnavailable() {
        guidanceJob?.cancel()
        if (following) {
            waitingForLocation = true
            updateGuidance("Location unavailable · Follow the highlighted trail")
        }
    }

    fun locationPaused() {
        guidanceJob?.cancel()
        if (following) updateGuidance("Waiting for GPS · Follow the highlighted trail")
    }

    fun onLocation(fix: Location) {
        val current = session.route ?: return
        if (!following || guidanceJob?.isActive == true) return
        waitingForLocation = false
        if (fix.accuracy > 60f) {
            updateGuidance("GPS is imprecise · Follow the highlighted trail")
            return
        }
        guidanceJob = scope.launch {
            val point = fix.mapPoint()
            val match = withContext(Dispatchers.Default) { current.matchPosition(point) }
            if (session.route !== current || !following) return@launch
            val lastPoint = current.points.last()
            when {
                match.distanceM > maxOf(35.0, fix.accuracy * 2.0) ->
                    updateGuidance("Off the highlighted trail · Check the map")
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

    fun end() {
        guidanceJob?.cancel()
        session.following = false
        centersOnLocation = true
        waitingForLocation = false
        stopLocation()
        session.route = null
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
