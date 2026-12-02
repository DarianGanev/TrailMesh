package org.trailmesh.app.maps

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

internal class OfflineMapViewport(bounds: BoundsE7, widthDp: Double, heightDp: Double) {
    private val west = longitudeX(bounds.west / 1e7)
    private val east = longitudeX(bounds.east / 1e7)
    private val north = latitudeY(bounds.north / 1e7)
    private val south = latitudeY(bounds.south / 1e7)
    private val viewportWidth = widthDp / 512
    private val viewportHeight = heightDp / 512

    val minimumZoom = log2(maxOf(viewportWidth / (east - west), viewportHeight / (south - north)))

    fun center(latitude: Double, longitude: Double, zoom: Double): Center {
        val scale = 2.0.pow(zoom)
        val x = inside(longitudeX(longitude), west, east, viewportWidth / (2 * scale))
        val y = inside(latitudeY(latitude), north, south, viewportHeight / (2 * scale))
        return Center(atan(sinh(PI * (1 - 2 * y))) * 180 / PI, x * 360 - 180)
    }

    private fun inside(center: Double, start: Double, end: Double, halfSpan: Double): Double {
        val near = start + halfSpan
        val far = end - halfSpan
        return if (near <= far) center.coerceIn(near, far) else (start + end) / 2
    }

    private fun longitudeX(longitude: Double) = (longitude + 180) / 360
    private fun latitudeY(latitude: Double): Double {
        val radians = latitude.coerceIn(-85.05112878, 85.05112878) * PI / 180
        return (1 - ln(tan(PI / 4 + radians / 2)) / PI) / 2
    }

    data class Center(val latitude: Double, val longitude: Double)
}
