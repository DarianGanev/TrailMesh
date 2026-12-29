package org.trailmesh.app.messaging

import com.google.crypto.tink.subtle.Ed25519Sign
import com.google.crypto.tink.util.Bytes
import java.security.GeneralSecurityException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.trailmesh.app.security.ReportSigner

class PrivateMailboxTest {
    private val now = 1_800_000_000_000L
    private val alice = mailbox(1)
    private val bob = mailbox(2)
    private val relay = mailbox(3)
    private val sender = verified(alice)
    private val recipient = verified(bob)

    @Test
    fun opensTheSameLetterAsCryptoKitFixture() {
        val encoded = "ARYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWAAABoxhcUAAAAAGjHYKsAGgTQxk8bwyqElAzmEJ0hSFQLj5Tsyas0QF92ytR5tJN+ZQFzgGRmUVmUd3LTyIYJ/Vr2prpfLoyO0hBtnCDxYYk9lZS+6UGT73kCD26yruhQA67FLX3M2sLBQQZOdAO5p7S8uP1iR4ivd248j1XPL/lfDl7knVzMIvp3MhbBN7dKSvbtXSUGMYyA+krAMOOs25i1ETeA0qvl/R27sc6CnWMvm8Cg1GazxM3pn0fNuCT0ragI+irTmSBP7vy5V4AVWqrEOeyJMZWM3hXXOE="
        val packet = Bytes.copyFrom(java.util.Base64.getDecoder().decode(encoded))
        assertEquals("9E92 A4E6 8CC0 AD9A A0CF", alice.card.fingerprint)
        assertEquals("Среща до хижата", bob.receive(sender, packet, now).text)
    }

    @Test
    fun cardNeedsBothSignatureAndInPersonCheck() {
        val raw = bob.card.encode()
        val scanned = ContactCard(raw)
        assertEquals(recipient.card.digest, VerifiedContact.confirm(scanned, bob.card.fingerprint).card.digest)
        assertThrows(IllegalArgumentException::class.java) { VerifiedContact.confirm(scanned, alice.card.fingerprint) }
        raw[67]++
        assertThrows(GeneralSecurityException::class.java) { ContactCard(raw) }
    }

    @Test
    fun onlyRecipientReadsAndOnlyMatchingReceiptConfirms() {
        val text = "Среща до хижата"
        val first = alice.send(recipient, text, now)
        val second = alice.send(recipient, text, now)
        assertNotEquals(first.id, second.id)
        assertFalse(first.envelope.toByteArray().decodeToString().contains(text))
        val received = bob.receive(sender, first.envelope, now)
        assertEquals(text, received.text)
        assertEquals(first.id, received.id)
        val receipt = bob.receipt(received, now + 1)
        assertEquals(MessageDelivery.DELIVERED, alice.confirm(recipient, receipt, first, now + 2))
        assertThrows(IllegalArgumentException::class.java) { alice.confirm(recipient, receipt, second, now + 2) }
        assertThrows(IllegalArgumentException::class.java) { alice.receive(recipient, receipt, now + 2) }
        assertThrows(GeneralSecurityException::class.java) { bob.receive(verified(relay), first.envelope, now) }
        val redirected = first.envelope.toByteArray()
        relay.card.tag.copyInto(redirected, 1)
        assertThrows(GeneralSecurityException::class.java) { relay.receive(sender, Bytes.copyFrom(redirected), now) }
        val changed = first.envelope.toByteArray()
        changed[changed.lastIndex]++
        assertThrows(GeneralSecurityException::class.java) { bob.receive(sender, Bytes.copyFrom(changed), now) }
    }

    @Test
    fun limitsUseUtf8BytesAndExpireAtTheBoundary() {
        val envelope = alice.send(recipient, "я".repeat(512), now).envelope
        assertEquals(512, bob.receive(sender, envelope, now + 86_399_999).text.length)
        assertThrows(IllegalArgumentException::class.java) { bob.receive(sender, envelope, now + 86_400_000) }
        assertThrows(IllegalArgumentException::class.java) { bob.receive(sender, envelope, now - 300_001) }
        assertThrows(IllegalArgumentException::class.java) { alice.send(recipient, "я".repeat(513), now) }
    }

    private fun verified(box: PrivateMailbox) = VerifiedContact.confirm(box.card, box.card.fingerprint)

    private fun mailbox(index: Int): PrivateMailbox {
        fun seed(offset: Int) = ByteArray(32) { (index + offset).toByte() }
        val signer = object : ReportSigner {
            override val publicKey = Ed25519Sign.KeyPair.newKeyPairFromSeed(seed(0)).publicKey
            override fun sign(message: ByteArray) = Ed25519Sign(seed(0)).sign(message)
        }
        return PrivateMailbox(signer, seed(10), seed(20))
    }
}
