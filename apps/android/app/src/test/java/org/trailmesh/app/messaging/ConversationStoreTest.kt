package org.trailmesh.app.messaging

import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConversationStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val a = ContactBook.create().mailbox
    private val b = ContactBook.create().mailbox
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun store(owner: PrivateMailbox, peer: PrivateMailbox) = ConversationStore(
        folder.root, key, owner, VerifiedContact.confirm(peer.card, peer.card.fingerprint),
    )

    @Test fun persistedMessageAndReceipt() {
        val sender = store(a, b)
        val recipient = store(b, a)
        val contact = VerifiedContact.confirm(b.card, b.card.fingerprint)
        sender.send("Среща до хижата", 100)
        val first = store(a, b).load().single()
        val envelope = first.pending(contact).envelope
        assertEquals(MessageDelivery.EXPIRED, first.status(86_400_100))
        val receipt = recipient.receive(envelope, 101)
        recipient.receive(envelope, 102)
        assertEquals(first.text, store(b, a).load().single().text)
        val second = sender.send("Next", 103).last()
        assertThrows(IllegalArgumentException::class.java) { sender.confirm(second.id, receipt, 104) }
        sender.confirm(first.id, receipt, 105)
        assertEquals(listOf(MessageDelivery.DELIVERED, MessageDelivery.PENDING), store(a, b).load().map { it.delivery })
        sender.clear()
        assertTrue(sender.load().isEmpty())
        assertEquals(1, recipient.load().size)
    }

    @Test fun rejectCorruptionAndCrossContactCopies() {
        val chat = store(a, b)
        assertThrows(IllegalArgumentException::class.java) { chat.send("  ", 100) }
        chat.send("Private trail note", 100)
        val file = folder.root.listFiles()!!.single()
        val data = file.readBytes()
        assertFalse(data.decodeToString().contains("Private trail note"))
        val other = store(a, ContactBook.create().mailbox)
        other.send("Another", 101)
        file.copyTo(folder.root.listFiles()!!.single { it != file }, overwrite = true)
        assertThrows(GeneralSecurityException::class.java) { other.load() }
        data[19] = data[19].inc()
        file.writeBytes(data)
        assertThrows(GeneralSecurityException::class.java) { chat.send("Do not overwrite", 102) }
        assertArrayEquals(data, file.readBytes())
    }
}
