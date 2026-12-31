package org.trailmesh.app

import android.view.View
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.trailmesh.app.maps.ExploreRegionState
import org.trailmesh.app.maps.FieldPlaceDetails
import org.trailmesh.app.maps.HikingRoute
import org.trailmesh.app.maps.MapFailure
import org.trailmesh.app.maps.MapPoint
import org.trailmesh.app.maps.MountainPlace
import org.trailmesh.app.maps.ReportPoint
import org.trailmesh.app.maps.RouteParser
import org.trailmesh.app.maps.matchPosition
import org.trailmesh.app.persistence.ReportBounds
import org.trailmesh.app.persistence.StoredReport
import org.trailmesh.app.relevance.Area
import org.trailmesh.app.relevance.GeoPoint
import org.trailmesh.app.relevance.RelevanceContext
import org.trailmesh.app.session.FieldSessionPanel
import org.trailmesh.app.session.FieldSessionPlan

internal fun MainActivity.showNearby() {
    if (nearbyPanel != null) return
    nearbyPanel = FieldSessionPanel(this, atlas, scope, ::nearbyPlans,
        hasRoute = region.fieldRouteSession.route != null,
        canChooseArea = { nativeMap != null && fieldLayers != null },
        chooseArea = ::chooseNearbyArea,
    ) {
        nearbyPanel = null
        refreshFieldReports()
    }.also { it.show() }
}

private fun MainActivity.chooseNearbyArea() {
    startMapPointSelection(
        select = { selection ->
            nearbyArea = selection.point
            root.post(::showNearby)
        },
        cancelled = { root.post(::showNearby) },
    )
    areaDiagram?.visibility = View.VISIBLE
    pickerHeading?.text = "Set sharing area"
    pickerHint?.text = "Move the map to set the center of your 5 km sharing area."
    pickerBack?.contentDescription = "Back to Nearby"
}

private fun MainActivity.nearbyPlans(): List<FieldSessionPlan> {
    val installed = region.state.value as? ExploreRegionState.Ready ?: return emptyList()
    return buildList {
        val route = region.fieldRouteSession.route
        if (route != null) {
            try {
                add(FieldSessionPlan(route.relevance(), "Selected route · Within 1 km"))
            } catch (_: MapFailure) {
                // When the route is too detailed, the user can explicitly choose the map area.
            }
        }
        val point = nearbyArea
        if (point != null && installed.contains(point)) {
            add(FieldSessionPlan(
                RelevanceContext(manualArea = Area(GeoPoint(point.latE7, point.lonE7), 5_000)),
                "Selected map area",
            ))
        }
    }
}

internal fun MainActivity.showSavedReports() {
    val state = region.state.value as? ExploreRegionState.Ready
    if (state == null) fieldReports.show(ReportBounds(), withoutMap = { showOfflineMaps() })
    else fieldReports.show(reportBounds(state))
}

internal fun MainActivity.openMapReport(report: StoredReport) {
    val layers = fieldLayers ?: return
    layers.selectReport(MapPoint(report.latE7, report.lonE7))
    fieldReports.details(
        report,
        fromMap = true,
        onClosed = { if (fieldLayers === layers) layers.selectReport(null) },
    )
}

internal fun MainActivity.refreshFieldReports() {
    if (!resumed) return
    fieldReports.refreshOpenReports()
    val ready = region.state.value as? ExploreRegionState.Ready
    if (ready != null && fieldLayers != null) scheduleReports(ready)
}

internal fun MainActivity.reportBounds(state: ExploreRegionState.Ready) =
    state.extent.let { ReportBounds(it.south, it.north, it.west, it.east) }

internal fun MainActivity.showPlaceReports(place: MountainPlace, back: () -> Unit) {
    val installed = region.state.value as? ExploreRegionState.Ready ?: return
    fieldReports.showScoped(
        FieldPlaceDetails.reportsTitle(place), routeReportBounds(listOf(place.point), reportBounds(installed)),
        includes = { point -> RouteParser.distance(place.point, point) <= 1_000 },
        back = back,
    )
}

internal fun MainActivity.showRouteReports(route: HikingRoute, back: () -> Unit) {
    val installed = region.state.value as? ExploreRegionState.Ready ?: return
    fieldReports.showScoped("Reports along the route", routeReportBounds(route.points, reportBounds(installed)),
        includes = { point -> route.matchPosition(point).distanceM <= 1_000 },
        back = back,
    )
}

private fun MainActivity.routeReportBounds(points: List<MapPoint>, regionBounds: ReportBounds): ReportBounds {
    val latPadding = 100_000L
    val extremeLatitude = points.maxOf { kotlin.math.abs(it.latE7) } + latPadding
    val longitudeScale = kotlin.math.cos(Math.toRadians(extremeLatitude / 1e7)).coerceAtLeast(0.001)
    val lonPadding = (latPadding / longitudeScale).toLong()
    return ReportBounds(
        south = maxOf(regionBounds.south, points.minOf { it.latE7 } - latPadding),
        north = minOf(regionBounds.north, points.maxOf { it.latE7 } + latPadding),
        west = maxOf(regionBounds.west, points.minOf { it.lonE7 } - lonPadding),
        east = minOf(regionBounds.east, points.maxOf { it.lonE7 } + lonPadding),
    )
}

internal fun MainActivity.scheduleReports(state: ExploreRegionState.Ready) {
    if (fieldLayers == null) return
    reportRefresh?.cancel()
    reportRefresh = scope.launch {
        publishMapReports(mapReports)
        while (isActive && resumed) {
            val refresh = try {
                fieldReports.mapRows(reportBounds(state))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            publishMapReports(refresh)
            delay(30_000L)
        }
    }
}

private fun MainActivity.publishMapReports(reports: List<StoredReport>) {
    val now = System.currentTimeMillis()
    val maps = region.state.value as? ExploreRegionState.Ready
    mapReports = reports.filter {
        it.isCurrentAt(now) && maps?.contains(MapPoint(it.latE7, it.lonE7)) == true
    }
    fieldLayers?.showReports(mapReports)
    fieldRoutes?.refreshReports(mapReports)
    reportExpiry?.cancel()
    val expiry = mapReports.minOfOrNull { it.effectiveExpiresAt } ?: return
    reportExpiry = scope.launch {
        delay((expiry - now).coerceAtLeast(1L))
        publishMapReports(mapReports)
    }
}

internal fun MainActivity.startMapPointSelection(select: (ReportPoint) -> Unit, cancelled: (() -> Unit)? = null) {
    placeTap?.cancel()
    // A delayed Locate fix must not move the map under the user's next tap.
    locationTimeout?.cancel()
    locationOneShot = null
    releaseUnusedLocation()
    chooseReportPoint = select
    cancelMapPicking = cancelled
    areaDiagram?.visibility = View.GONE
    pickerHeading?.text = "Set report location"
    pickerHint?.text = "Move the map until the pin marks what you saw."
    pickerBack?.contentDescription = "Back to report"
    pickerTarget?.visibility = View.VISIBLE
    fieldActionButtons.forEach { it.isEnabled = false }
    mapControls?.let { controls ->
        for (index in 0 until controls.childCount) {
            val child = controls.getChildAt(index)
            if (child !== pickLocation && child !== pickerTarget && child.visibility == View.VISIBLE) {
                hiddenForPicker.add(child)
                child.visibility = View.INVISIBLE
            }
        }
    }
    pickLocation?.visibility = View.VISIBLE
}

internal fun MainActivity.finishMapPointSelection() {
    chooseReportPoint = null
    cancelMapPicking = null
    fieldActionButtons.forEach { it.isEnabled = true }
    hiddenForPicker.forEach { if (it.visibility == View.INVISIBLE) it.visibility = View.VISIBLE }
    hiddenForPicker.clear()
    pickerTarget?.visibility = View.GONE
    pickLocation?.visibility = View.GONE
}

internal fun MainActivity.cancelMapPointSelection() {
    val cancelled = cancelMapPicking
    finishMapPointSelection()
    cancelled?.invoke()
}
