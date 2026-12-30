package org.trailmesh.app.maps

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class HikingTimeTest {
    private val terrain = File("missing.pmtiles")
    private val route = HikingRoute(listOf(MapPoint(0, 0), MapPoint(0, 100000)), 4.0, 3700.0)

    @Test fun climbingAndDescendingCostDifferentAmounts() {
        val climb = route.copy(elevation = listOf(1900.0, 2300.0, 2600.0)).withHikingTime(terrain)
        assertEquals(8921.475, climb.seconds, 0.01)
        assertEquals(4147.275, climb.remainingSeconds(2.0), 0.01)
        assertEquals(2073.6375, climb.remainingSeconds(1.0), 0.01)
        assertEquals(0.0, climb.remainingSeconds(0.0), 0.01)
        val descent = route.copy(elevation = climb.elevation.reversed()).withHikingTime(terrain)
        assertEquals(6195.85, descent.seconds, 0.01)
    }

    @Test fun altitudeAdjustmentOnlyAppliesToHighSectionsAndHasACap() {
        assertEquals(690.0, hikingSeconds(1.0, 800.0, 800.0), 0.01)
        assertEquals(793.5, hikingSeconds(1.0, 2500.0, 2500.0), 0.01)
        assertEquals(819.375, hikingSeconds(1.0, 3100.0, 3100.0), 0.01)
    }

    @Test fun unavailableTerrainKeepsTheRouterEstimate() {
        val result = route.copy(elevation = listOf(0.0, 0.0)).withHikingTime(terrain)
        assertTrue(result.elevation.isEmpty())
        assertEquals(3700.0, result.seconds, 0.01)
        assertEquals(1850.0, result.remainingSeconds(2.0), 0.01)
    }
}
