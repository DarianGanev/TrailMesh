package org.trailmesh.app

import android.app.AlertDialog
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.maps.MapLibreMap
import org.trailmesh.app.maps.ExploreRegionState
import org.trailmesh.app.maps.FieldMapLayers
import org.trailmesh.app.maps.FieldPlaceDetails
import org.trailmesh.app.maps.PlaceIndex
import org.trailmesh.app.maps.ReportPoint
import org.trailmesh.app.maps.mapPoint

internal fun MainActivity.bindMapTaps(
    state: ExploreRegionState.Ready,
    map: MapLibreMap,
    layers: FieldMapLayers,
    places: Deferred<PlaceIndex?>,
) {
    map.addOnMapClickListener { coordinate ->
        placeTap?.cancel()
        sketchTap?.let {
            it(coordinate.mapPoint())
            return@addOnMapClickListener true
        }
        val select = chooseReportPoint
        if (select != null) {
            val point = coordinate.mapPoint()
            if (state.contains(point)) {
                finishMapPointSelection()
                select(ReportPoint(point, 0))
            }
            return@addOnMapClickListener true
        }
        val ids = FieldMapLayers.tappedReports(map, coordinate, dp(18).toFloat())
        val now = System.currentTimeMillis()
        val matches = mapReports.filter { it.bundleID in ids && it.isCurrentAt(now) }
        when (matches.size) {
            0 -> {
                val rendered = FieldMapLayers.tappedPlace(map, coordinate, dp(20).toFloat(), state.coverage)
                    ?: return@addOnMapClickListener false
                placeTap = scope.launch {
                    val place = withContext(Dispatchers.Default) {
                        places.await()?.resolveRendered(rendered) ?: rendered
                    }
                    if (fieldLayers !== layers || chooseReportPoint != null || !hasWindowFocus()) return@launch
                    selectedPlace = place
                    renderMapHeading()
                    if (FieldPlaceDetails.supports(place)) fieldPlaces.show(place)
                    else fieldRoutes?.planFromLocation(place)
                }
                true
            }
            1 -> {
                openMapReport(matches.single())
                true
            }
            else -> {
                AlertDialog.Builder(this).setTitle("Reports at this spot")
                    .setItems(matches.map { fieldReports.reportTitle(it) }.toTypedArray()) { _, index ->
                        openMapReport(matches[index])
                    }.setNegativeButton("Close", null).show()
                true
            }
        }
    }
}
