package org.trailmesh.app.messaging

import org.junit.Assert.*
import org.junit.Test

class EncounterScheduleTest {
    @Test fun idleLinkYieldsToNewPeer() {
        val schedule = EncounterSchedule()
        schedule.begin("first", 0)
        schedule.activity(1000)
        schedule.activity(15000)
        assertFalse(schedule.timedOut(21000))
        assertTrue(schedule.timedOut(35000))
        schedule.finish(35000)
        assertFalse(schedule.available("first", 35001))
        assertTrue(schedule.available("next", 35001))
        assertTrue(schedule.available("first", 80000))
    }

    @Test fun failedHandshakeCanRetry() {
        val schedule = EncounterSchedule()
        schedule.begin("first", 0)
        assertFalse(schedule.available("other", 100))
        assertTrue(schedule.timedOut(30000))
        schedule.finish(30000)
        assertFalse(schedule.timedOut(38000))
        assertTrue(schedule.available("first", 38000))
    }
}
