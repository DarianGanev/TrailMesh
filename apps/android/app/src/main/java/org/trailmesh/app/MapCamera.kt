package org.trailmesh.app

import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLngBounds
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
    val extent = if (mapNetwork == null) state.extent else
        org.trailmesh.app.maps.BoundsE7(216000000, 408000000, 291000000, 447000000)
    var viewport: OfflineMapViewport? = null
    var lastZoom = Double.NaN
    fun updateBounds() {
        val area = viewport ?: return
        val zoom = map.cameraPosition.zoom
        if (zoom == lastZoom) return
        lastZoom = zoom

        // Limit the center during the gesture so the visible edges stop at the pack boundary.
        val ne = area.center(extent.north / 1e7, extent.east / 1e7, zoom)
        val sw = area.center(extent.south / 1e7, extent.west / 1e7, zoom)
        map.setLatLngBoundsForCameraTarget(LatLngBounds.from(
            ne.latitude, ne.longitude, sw.latitude, sw.longitude,
        ))
    }

    fun updateViewport() {
        if (mapView !== view || view.width == 0 || view.height == 0) return
        val density = resources.displayMetrics.density.toDouble()
        val area = OfflineMapViewport(extent, view.width / density, view.height / density)
        viewport = area
        lastZoom = Double.NaN
        map.setMinZoomPreference(area.minimumZoom.coerceIn(0.0, map.maxZoomLevel))
        updateBounds()
    }
    view.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) updateViewport()
    }
    map.addOnCameraMoveListener {
        if (mapView === view) {
            updateBounds()
            positionStops(map)
        }
    }
    map.addOnCameraIdleListener {
        if (mapView === view) {
            updateBounds()
            fieldLayers?.fitPlaceLabels(map, view.width, view.height, resources.displayMetrics.density)
            renderMapHeading()
            updateWeather()
        }
    }
    updateViewport()
}
