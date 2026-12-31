package org.trailmesh.app.maps

import kotlin.math.cos
import kotlin.math.sin

private data class Vector(val x: Double, val y: Double, val z: Double) {
    operator fun minus(b: Vector) = Vector(x - b.x, y - b.y, z - b.z)
    operator fun times(t: Double) = Vector(x * t, y * t, z * t)
    fun dot(b: Vector) = x * b.x + y * b.y + z * b.z
}

internal fun reportPath(points: List<MapPoint>): List<MapPoint> {
    need(points.size >= 2, MapError.RELEVANCE_TOO_COMPLEX)
    if (points.size <= 2048) return points
    need(points.any { it != points.first() }, MapError.RELEVANCE_TOO_COMPLEX)

    // Measure against Earth-centered chords so crossing the date line needs no special case.
    val path = points.map {
        val lat = Math.toRadians(it.latE7 / 1e7)
        val lon = Math.toRadians(it.lonE7 / 1e7)
        Vector(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat)) * 6_371_000.0
    }
    for (tolerance in listOf(10.0, 20.0)) {
        val kept = mutableListOf(points.first())
        val pending = ArrayDeque<Int>()
        pending.addLast(points.lastIndex)
        var start = 0
        while (pending.isNotEmpty() && kept.size < 2048) {
            val end = pending.last()
            val chord = path[end] - path[start]
            val length2 = chord.dot(chord)
            var worst = tolerance * tolerance
            var split = -1
            for (i in start + 1 until end) {
                val relative = path[i] - path[start]
                val t = if (length2 == 0.0) 0.0 else (relative.dot(chord) / length2).coerceIn(0.0, 1.0)
                val delta = relative - chord * t
                val error = delta.dot(delta)
                if (error > worst) {
                    worst = error
                    split = i
                }
            }
            if (split < 0) {
                kept.add(points[end])
                start = pending.removeLast()
            } else {
                // Keep recursion balanced even on long zigzags.
                val margin = (end - start) / 8
                pending.addLast(split.coerceIn(start + margin, end - margin))
            }
        }
        if (pending.isEmpty()) return kept
    }
    throw MapFailure(MapError.RELEVANCE_TOO_COMPLEX)
}
