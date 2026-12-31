package org.trailmesh.app.messaging

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class ContactBookTest {
    private val book = ContactBook.create()
    private val peer = ContactBook.create().mailbox
    private val card = peer.card
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun scanAndReopen() {
        val matrix = QRCodeWriter().encode(card.qr, BarcodeFormat.QR_CODE, 500, 500)
        val pixels = IntArray(500 * 500) { if (matrix[it % 500, it / 500]) 0 else -1 }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(500, 500, pixels)))
        val result = QRCodeReader().decode(bitmap, mapOf(DecodeHintType.PURE_BARCODE to true))
        val scanned = scanCard(result.text)
        val saved = book.add(" Иван ", scanned, card.fingerprint)
        val bytes = saved.seal(key)
        val loaded = ContactBook.open(key, bytes)
        assertTrue(book.mailbox.card.digest == loaded.mailbox.card.digest)
        val recipient = loaded.contacts.getValue("Иван")
        val pending = loaded.mailbox.send(recipient, "Meet at the hut", 100)
        val sender = VerifiedContact.confirm(book.mailbox.card, book.mailbox.card.fingerprint)
        assertEquals("Meet at the hut", peer.receive(sender, pending.envelope, 101).text)
        assertTrue(ContactBook.open(key, loaded.remove("Иван").seal(key)).contacts.isEmpty())
        bytes[30] = bytes[30].inc()
        assertThrows(GeneralSecurityException::class.java) { ContactBook.open(key, bytes) }
    }

    @Test fun rejectUnverifiedOrConflictingCards() {
        val invalid = IllegalArgumentException::class.java
        assertThrows(invalid) { scanCard(card.qr.dropLast(1)) }
        assertThrows(invalid) { book.checkCard(book.mailbox.card) }
        assertThrows(invalid) { book.add("Ivan", card, "wrong code") }
        val saved = book.add("Ivan", card, card.fingerprint)
        assertThrows(invalid) { saved.checkCard(card) }
        val another = ContactBook.create().mailbox.card
        assertThrows(invalid) { saved.add("ivan", another, another.fingerprint) }
        assertEquals(card.digest, saved.contacts.getValue("Ivan").card.digest)
    }
}
