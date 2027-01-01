package org.trailmesh.app

import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.trailmesh.app.maps.ExploreRegionState
import org.trailmesh.app.maps.OfflineMapViewport

internal fun MainActivity.initialMapCamera(): CameraPosition {
    // Fit the valley between the heading and dock using the DEM's z12 projection.
    val metrics = resources.displayMetrics
    val width = (content.width.takeIf { it > 0 } ?: metrics.widthPixels) / metrics.density
    val height = (content.height.takeIf { it > 0 } ?: metrics.heightPixels) / metrics.density
    val scale = minOf((width - 132) / 355, (height - 240) / 714).coerceIn(.16f, 1f)
    val mountain = region.selected
    return CameraPosition.Builder()
        .target(LatLng(mountain.latitude + .0001628 / scale, mountain.longitude))
        .zoom(12 + kotlin.math.log2(2400.0 * scale / 512))
        .build()
}

internal fun MainActivity.bindMapCamera(view: MapView, map: MapLibreMap, state: ExploreRegionState.Ready) {
    map.setLatLngBoundsForCameraTarget(bounds(state))
    var viewport: OfflineMapViewport? = null
    fun updateViewport() {
        if (mapView !== view || view.width == 0 || view.height == 0) return
        val density = resources.displayMetrics.density.toDouble()
        val resizedViewport = OfflineMapViewport(
            state.extent, view.width / density, view.height / density,
        )
        viewport = resizedViewport
        map.setMinZoomPreference(resizedViewport.minimumZoom.coerceIn(0.0, map.maxZoomLevel))
        constrainMapCamera(map, resizedViewport)
    }
    view.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) updateViewport()
    }
    map.addOnCameraMoveListener { if (mapView === view) positionStops(map) }
    map.addOnCameraIdleListener {
        if (mapView === view && !constrainMapCamera(map, viewport)) {
            fieldLayers?.fitPlaceLabels(map, view.width, view.height, resources.displayMetrics.density)
            renderMapHeading()
        }
    }
    updateViewport()
}

private fun constrainMapCamera(map: MapLibreMap, viewport: OfflineMapViewport?): Boolean {
    viewport ?: return false
    val camera = map.cameraPosition
    val target = camera.target ?: return false
    val zoom = maxOf(camera.zoom, map.minZoomLevel)
    val center = viewport.center(target.latitude, target.longitude, zoom)
    if (kotlin.math.abs(center.latitude - target.latitude) < 1e-7 &&
        kotlin.math.abs(center.longitude - target.longitude) < 1e-7 && zoom == camera.zoom
    ) return false
    map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(center.latitude, center.longitude), zoom))
    return true
}
