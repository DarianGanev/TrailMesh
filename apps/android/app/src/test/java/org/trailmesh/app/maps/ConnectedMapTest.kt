package org.trailmesh.app.maps

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ConnectedMapTest {
    @Test fun automaticStartsEasyAndManualNeverEscalates() {
        assertEquals((1..6).toList(), gradeCandidates(-1).toList())
        for (limit in 0..6) assertEquals(listOf(limit), gradeCandidates(limit).toList())
    }

    @Test fun onlyShowAGapBeyondTheEndpointTolerance() {
        val finish = MapPoint(421700000, 233000000)
        val session = FieldRouteSession()
        session.route = HikingRoute(listOf(MapPoint(421600000, 233000000), finish), 1.1, 1500.0)
        fun pin(offset: Long) = MountainPlace("pin", "Pin", emptyList(), "point",
            MapPoint(finish.latE7 + offset, finish.lonE7))
        session.destination = pin(1000)
        assertEquals(0, session.gapMeters)
        session.destination = pin(5000)
        assertTrue(session.gapMeters in 55..56)
        assertEquals(finish, session.route?.points?.last())
        session.clear()
        assertEquals(0, session.gapMeters)
    }

    @Test fun bulgarianSearchHasBothEndsOfTheNationalExample() {
        val places = File("../../shared/guides/bulgaria.tsv").readLines().map { it.split('\t') }
        assertTrue(places.any { it[0] == "Sofia" && it[1] == "София" })
        assertTrue(places.any { it[0] == "Musala" && it[1] == "Мусала" })
        for (place in places) {
            assertEquals(5, place.size)
            assertTrue(MapPoint(place[3].toLong(), place[4].toLong()).valid())
        }
    }
}
