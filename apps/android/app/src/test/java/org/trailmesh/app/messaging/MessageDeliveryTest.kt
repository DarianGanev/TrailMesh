package org.trailmesh.app.messaging

import org.junit.Assert.assertEquals
import org.junit.Test
import org.trailmesh.app.messaging.MessageDelivery.Event

class MessageDeliveryTest {
    @Test
    fun transportCannotConfirmDelivery() {
        val sent = MessageDelivery.PENDING.applying(Event.TRANSPORT_ACCEPTED)
        assertEquals(MessageDelivery.PENDING, sent)
        val uncertain = sent.applying(Event.CONFIRMATION_LOST)
        assertEquals(MessageDelivery.UNKNOWN, uncertain)
        val relayed = uncertain.applying(Event.RELAY_STORED)
        assertEquals(MessageDelivery.RELAYED, relayed)
        assertEquals(MessageDelivery.RELAYED, relayed.applying(Event.CONFIRMATION_LOST))
    }

    @Test
    fun onlyVerifiedReceiptCanResolveExpiry() {
        val expired = MessageDelivery.RELAYED.applying(Event.LIFETIME_ENDED)
        assertEquals(MessageDelivery.EXPIRED, expired)
        assertEquals(MessageDelivery.EXPIRED, expired.applying(Event.RELAY_STORED))
        val delivered = expired.applying(Event.VERIFIED_RECIPIENT_RECEIPT)
        assertEquals(MessageDelivery.DELIVERED, delivered)
        assertEquals(MessageDelivery.DELIVERED, delivered.applying(Event.LIFETIME_ENDED))
    }
}
