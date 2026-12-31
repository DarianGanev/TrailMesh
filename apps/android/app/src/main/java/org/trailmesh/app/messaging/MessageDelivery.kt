package org.trailmesh.app.messaging

internal enum class MessageDelivery {
    PENDING, RELAYED, UNKNOWN, EXPIRED, DELIVERED;

    enum class Event {
        TRANSPORT_ACCEPTED, RELAY_STORED, CONFIRMATION_LOST, LIFETIME_ENDED, VERIFIED_RECIPIENT_RECEIPT
    }

    // Only the receipt verifier may supply VERIFIED_RECIPIENT_RECEIPT for this message.
    fun applying(event: Event): MessageDelivery = when {
        this == DELIVERED || event == Event.VERIFIED_RECIPIENT_RECEIPT -> DELIVERED
        this == EXPIRED || event == Event.LIFETIME_ENDED -> EXPIRED
        event == Event.RELAY_STORED -> RELAYED
        this == PENDING && event == Event.CONFIRMATION_LOST -> UNKNOWN
        else -> this
    }
}
