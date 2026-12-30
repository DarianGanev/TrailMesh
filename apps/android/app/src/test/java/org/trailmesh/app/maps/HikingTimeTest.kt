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

    @Test fun unavailableTerrainKeepsTheRouterEstimate() {
        val result = route.copy(elevation = listOf(0.0, 0.0)).withHikingTime(terrain)
        assertTrue(result.elevation.isEmpty())
        assertEquals(3700.0, result.seconds, 0.01)
        assertEquals(1850.0, result.remainingSeconds(2.0), 0.01)
    }
}
