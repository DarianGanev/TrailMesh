package org.trailmesh.app.messaging

import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PrivateRelayTest {
    @get:Rule val folder = TemporaryFolder()
    private val a = ContactBook.create().mailbox
    private val b = ContactBook.create().mailbox
    private val c = ContactBook.create().mailbox

    private inner class Phone(val owner: PrivateMailbox, peer: PrivateMailbox? = null) {
        val dir = folder.newFolder()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val contact = peer?.let { VerifiedContact.confirm(it.card, it.card.fingerprint) }
        val chat = contact?.let { ConversationStore(dir, key, owner, it) }
        fun session(now: Long = 101) = PrivateRelay(dir, key, owner,
            if (contact != null && chat != null) mapOf(contact to chat) else emptyMap()).apply { open(now) }
    }

    private fun meet(left: PrivateRelay, right: PrivateRelay) {
        val x = left.Link()
        val y = right.Link()
        var toLeft = listOf(right.hello(101))
        var toRight = listOf(left.hello(101))
        repeat(8) {
            val replies = toLeft.flatMap { x.receive(it, 101) }
            toLeft = toRight.flatMap { y.receive(it, 101) }
            toRight = replies
        }
    }

    @Test fun carryAcrossRestarts() {
        val sender = Phone(a, b)
        val recipient = Phone(b, a)
        val relay = Phone(c)
        sender.chat!!.send("Meet at the bridge", 100)
        meet(sender.session(), relay.session())
        assertEquals(MessageDelivery.RELAYED, sender.chat.load().single().delivery)
        meet(relay.session(), recipient.session())
        assertEquals("Meet at the bridge", recipient.chat!!.load().single().text)
        meet(relay.session(), sender.session())
        assertEquals(MessageDelivery.DELIVERED, sender.chat.load().single().delivery)
        meet(relay.session(), recipient.session())
        assertEquals(1, recipient.chat.load().size)
    }

    @Test fun lostReceiptRetriesWithoutDuplicatingText() {
        val sender = Phone(a, b)
        val recipient = Phone(b, a)
        val chat = requireNotNull(sender.chat)
        chat.send("First", 100)
        val x = sender.session()
        val y = recipient.session()
        assertEquals(MessageDelivery.PENDING, chat.load().single().delivery)
        val offer = x.Link().receive(y.hello(101), 101).single()
        val receiver = y.Link()
        receiver.receive(x.hello(101), 101)
        assertEquals(1, receiver.receive(offer, 101).size)
        assertEquals(MessageDelivery.UNKNOWN, chat.load().single().delivery)
        meet(sender.session(), recipient.session())
        assertEquals(MessageDelivery.DELIVERED, chat.load().single().delivery)
        assertEquals(1, recipient.chat!!.load().size)
    }

    @Test fun lateReceiptResolvesExpiredMessageWithoutForwardingIt() {
        val sender = Phone(a, b)
        val recipient = Phone(b, a)
        val chat = requireNotNull(sender.chat)
        chat.send("Here", 100)
        val x = sender.session()
        val y = recipient.session()
        val offer = x.Link().receive(y.hello(101), 101).single()
        val receiver = y.Link()
        receiver.receive(x.hello(101), 101)
        val reply = receiver.receive(offer, 200).single()
        val now = 86_400_100L
        val reopened = sender.session(now)
        assertEquals(MessageDelivery.EXPIRED, chat.load().single().status(now))
        assertEquals(33, reopened.hello(now).size)
        val link = reopened.Link()
        assertTrue(link.receive(y.hello(now), now).isEmpty())
        link.receive(reply, now)
        assertEquals(MessageDelivery.DELIVERED, chat.load().single().status(now))
    }

    @Test fun capacityReservesRoomForReceipts() {
        val sender = Phone(a, b)
        val recipient = Phone(b, a)
        val chat = requireNotNull(sender.chat)
        repeat(97) { chat.send("Queued $it", 100) }
        val x = sender.session()
        assertEquals(33 + 96 * 32, x.hello(101).size)
        recipient.chat!!.send("Returning", 101)
        val y = recipient.session()
        val offer = y.Link().receive(x.hello(101), 101).single()
        val link = x.Link()
        link.receive(y.hello(101), 101)
        link.receive(offer, 101)
        assertEquals(33 + 97 * 32, x.hello(101).size)
        assertEquals("Returning", chat.load().last().text)
    }

    @Test fun noCommitNoForwarding() {
        val sender = Phone(a, b)
        val relay = Phone(c)
        val recipient = Phone(b, a)
        sender.chat!!.send("Hello", 100)
        val x = sender.session()
        val y = relay.session()
        val source = x.Link()
        val offer = source.receive(y.hello(101), 101).single()
        val receiver = y.Link()
        receiver.receive(x.hello(101), 101)
        val stored = receiver.receive(offer, 101).single()
        val premature = stored.copyOf().apply { this[0] = 4 }
        assertTrue(source.receive(premature, 101).isEmpty())
        assertEquals(3, source.receive(stored, 101).single().first().toInt())
        assertEquals(MessageDelivery.UNKNOWN, sender.chat.load().single().delivery)
        meet(relay.session(), recipient.session())
        assertTrue(recipient.chat!!.load().isEmpty())
        meet(sender.session(), recipient.session())
        assertEquals(MessageDelivery.DELIVERED, sender.chat.load().single().delivery)
    }
}
