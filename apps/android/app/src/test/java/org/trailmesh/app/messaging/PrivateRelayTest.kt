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

    @Test fun noCommitNoForwarding() {
        val sender = Phone(a, b)
        val relay = Phone(c)
        val recipient = Phone(b, a)
        sender.chat!!.send("Hello", 100)
        val x = sender.session()
        val y = relay.session()
        val offer = x.Link().receive(y.hello(101), 101).single()
        val receiver = y.Link()
        receiver.receive(x.hello(101), 101)
        receiver.receive(offer, 101)
        meet(relay.session(), recipient.session())
        assertTrue(recipient.chat!!.load().isEmpty())
        assertEquals(33, sender.session(86_400_100).hello(86_400_100).size)
        meet(sender.session(), recipient.session())
        assertEquals(MessageDelivery.DELIVERED, sender.chat.load().single().delivery)
    }
}
