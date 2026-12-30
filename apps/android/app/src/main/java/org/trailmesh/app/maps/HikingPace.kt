package org.trailmesh.app.maps

import kotlin.math.abs

internal class HikingPace {
    private data class Fix(val time: Double, val kmLeft: Double, val secondsLeft: Double)

    private var start: Fix? = null
    private var previous: Fix? = null
    private var nearestKm = 0.0

    fun estimate(time: Double, kmLeft: Double, secondsLeft: Double): Double {
        val fix = Fix(time, kmLeft, secondsLeft)
        val first = start
        val last = previous
        val gap = time - (last?.time ?: time)
        // Do not learn from a clock change, a long gap, a map snap or backtracking.
        if (first == null || last == null || gap < 0 || gap > 600 ||
            abs(last.kmLeft - kmLeft) > 0.1 + 0.005 * gap || kmLeft > nearestKm + 0.1
        ) {
            start = fix
            previous = fix
            nearestKm = kmLeft
            return secondsLeft
        }
        previous = fix
        nearestKm = minOf(nearestKm, kmLeft)
        val expected = first.secondsLeft - secondsLeft
        if (first.kmLeft - kmLeft < 0.5 || expected < 600) return secondsLeft

        // Fade the fast-start allowance between halfway and the final quarter.
        val remaining = kmLeft / first.kmLeft
        val allowance = 0.2 * remaining * (4 * remaining - 1).coerceIn(0.0, 1.0)
        val pace = (time - first.time) / expected
        val adjustment = (pace - 1 + allowance).coerceIn(-0.3, 0.3)
        return secondsLeft * (1 + adjustment / 2)
    }
}
