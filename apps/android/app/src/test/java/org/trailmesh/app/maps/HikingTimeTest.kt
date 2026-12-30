package org.trailmesh.app.maps

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class HikingTimeTest {
    private val terrain = File("missing.pmtiles")
    private val route = HikingRoute(listOf(MapPoint(0, 0), MapPoint(0, 100000)), 4.0, 3700.0)

    @Test fun climbingAndDescendingCostDifferentAmounts() {
        val climb = route.copy(elevation = listOf(1900.0, 2300.0, 2600.0)).withHikingTime(terrain)
        assertEquals(8821.996, climb.seconds, 0.01)
        assertEquals(4156.796, climb.remainingSeconds(2.0), 0.01)
        assertEquals(2078.398, climb.remainingSeconds(1.0), 0.01)
        assertEquals(0.0, climb.remainingSeconds(0.0), 0.01)
        val descent = route.copy(elevation = climb.elevation.reversed()).withHikingTime(terrain)
        assertEquals(6485.746, descent.seconds, 0.01)
    }

    @Test fun concentratedClimbCostsMoreThanGradualClimb() {
        val gradual = route.copy(elevation = listOf(500.0, 700.0, 900.0)).withHikingTime(terrain)
        val steep = route.copy(elevation = listOf(500.0, 500.0, 900.0)).withHikingTime(terrain)
        assertEquals(300.0, steep.seconds - gradual.seconds, 0.01)
        assertEquals(steep.seconds - 1380.0, steep.remainingSeconds(2.0), 0.01)
        assertEquals(2880.0, hikingSeconds(2.0, 900.0, 500.0), 0.01)
    }

    @Test fun altitudeAdjustmentOnlyAppliesToHighSectionsAndHasACap() {
        assertEquals(690.0, hikingSeconds(1.0, 800.0, 800.0), 0.01)
        assertEquals(908.5, hikingSeconds(1.0, 2500.0, 2500.0), 0.01)
        assertEquals(938.125, hikingSeconds(1.0, 3100.0, 3100.0), 0.01)
    }

    @Test fun paceUsesTerrainTimeSinceJoiningAndLimitsTheCorrection() {
        val pace = HikingPace()
        pace.estimate(0.0, 4.0, 3600.0)
        assertEquals(3000.0, pace.estimate(200.0, 3.7, 3000.0), 0.01)
        assertEquals(2550.0, pace.estimate(300.0, 3.5, 3000.0), 0.01)
        assertEquals(2902.5, pace.estimate(900.0, 3.0, 2700.0), 0.01)
        assertEquals(2990.0, pace.estimate(1500.0, 2.9, 2600.0), 0.01)
    }

    @Test fun fasterFinishCountsMoreThanASlowStart() {
        for (samples in listOf(1, 10)) {
            val pace = HikingPace()
            for (step in 0..3) {
                pace.estimate(step * 500.0, 4 - step * 2.0 / 3, 2400 - step * 400.0)
            }
            var eta = 0.0
            for (step in 1..samples) {
                val fraction = step.toDouble() / samples
                eta = pace.estimate(1500 + 300 * fraction, 2 - fraction, 1200 - 600 * fraction)
            }
            assertEquals(536.25, eta, 0.01)
        }
    }

    @Test fun paceRestartsAfterAGapBacktrackJumpOrClockChange() {
        for ((time, km) in listOf(1001.0 to 3.0, 500.0 to 3.8, 401.0 to 2.0, 390.0 to 3.0)) {
            val pace = HikingPace()
            pace.estimate(0.0, 4.0, 3600.0)
            assertEquals(3100.0, pace.estimate(400.0, 3.4, 3100.0), 0.01)
            assertEquals(2400.0, pace.estimate(time, km, 2400.0), 0.01)
            assertEquals(2200.0, pace.estimate(time + 60, km - 0.1, 2200.0), 0.01)
        }
    }

    @Test fun unavailableTerrainKeepsTheRouterEstimate() {
        val result = route.copy(elevation = listOf(0.0, 0.0)).withHikingTime(terrain)
        assertTrue(result.elevation.isEmpty())
        assertEquals(3700.0, result.seconds, 0.01)
        assertEquals(1850.0, result.remainingSeconds(2.0), 0.01)
    }
}
