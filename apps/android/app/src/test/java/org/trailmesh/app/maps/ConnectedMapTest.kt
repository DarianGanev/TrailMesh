package org.trailmesh.app.maps

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ConnectedMapTest {
    @Test fun automaticStartsEasyAndManualNeverEscalates() {
        assertEquals((1..6).toList(), gradeCandidates(-1).toList())
        for (limit in 0..6) assertEquals(listOf(limit), gradeCandidates(limit).toList())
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
