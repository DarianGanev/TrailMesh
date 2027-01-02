package org.trailmesh.app.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class OfflineMapViewportTest {
    private val rila = BoundsE7(229_500_000, 417_500_000, 240_500_000, 425_000_000)

    @Test
    fun keepsTheVisibleLongitudeRangeInsideEitherEdge() {
        val viewport = OfflineMapViewport(rila, widthDp = 402.0, heightDp = 874.0)
        val zoom = 12.45
        val halfWidthDegrees = 402 * 360 / (512 * 2.0.pow(zoom) * 2)

        assertEquals(22.95 + halfWidthDegrees, viewport.center(42.18, 22.95, zoom).longitude, 1e-8)
        assertEquals(24.05 - halfWidthDegrees, viewport.center(42.18, 24.05, zoom).longitude, 1e-8)
        assertEquals(23.37, viewport.center(42.18, 23.37, zoom).longitude, 1e-8)
    }

    @Test
    fun zoomingOutKeepsTheDraggedEdgeAndAllowsAnImmediateReversePan() {
        val viewport = OfflineMapViewport(rila, widthDp = 402.0, heightDp = 874.0)
        val zoom = viewport.minimumZoom
        val east = viewport.center(42.18, 24.05, zoom)
        assertEquals(east, viewport.center(42.18, east.longitude + 0.000001, zoom))
        assertEquals(east.longitude - 0.01, viewport.center(42.18, east.longitude - 0.01, zoom).longitude, 1e-8)
        assertTrue(viewport.center(42.18, 24.05, zoom + 1).longitude > east.longitude)
    }

    @Test
    fun aTallerViewKeepsMoreDistanceFromTheNorthEdge() {
        val portrait = OfflineMapViewport(rila, widthDp = 402.0, heightDp = 874.0)
        val landscape = OfflineMapViewport(rila, widthDp = 874.0, heightDp = 402.0)
        val zoom = 12.45

        assertTrue(portrait.minimumZoom > landscape.minimumZoom)
        assertTrue(portrait.center(42.50, 23.37, zoom).latitude < landscape.center(42.50, 23.37, zoom).latitude)
    }
}
