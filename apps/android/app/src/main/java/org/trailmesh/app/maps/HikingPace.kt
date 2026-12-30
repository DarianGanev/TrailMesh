package org.trailmesh.app.maps

import kotlin.math.abs
import kotlin.math.expm1

internal class HikingPace {
    private data class Fix(val time: Double, val kmLeft: Double, val secondsLeft: Double)

    private var start: Fix? = null
    private var previous: Fix? = null
    private var recentElapsed = 0.0
    private var recentExpected = 0.0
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
            recentElapsed = 0.0
            recentExpected = 0.0
            start = fix
            previous = fix
            nearestKm = kmLeft
            return secondsLeft
        }
        // Decay in terrain time so a change in GPS sampling rate doesn't change the pace.
        val progress = (last.secondsLeft - secondsLeft).coerceAtLeast(0.0)
        val window = 240.0
        val faded = -expm1(-progress / window)
        val weight = if (progress > 0) window * faded / progress else 1.0
        recentElapsed = recentElapsed * (1 - faded) + gap * weight
        recentExpected = recentExpected * (1 - faded) + progress * weight
        previous = fix
        nearestKm = minOf(nearestKm, kmLeft)
        val expected = first.secondsLeft - secondsLeft
        if (first.kmLeft - kmLeft < 0.5 || expected < 600) return secondsLeft

        val remaining = kmLeft / first.kmLeft
        val pace = (time - first.time) / expected
        val overall = (pace - 1 + 0.2 * remaining).coerceIn(-0.3, 0.3)
        val recent = (recentElapsed / recentExpected - 1).coerceIn(-0.3, 0.3)

        // From halfway to the last quarter, shift up to 75% of the correction to recent pace.
        val blend = ((0.5 - remaining) * 3).coerceIn(0.0, 0.75)
        val adjustment = overall + blend * (recent - overall)
        return secondsLeft * (1 + adjustment / 2)
    }
}
