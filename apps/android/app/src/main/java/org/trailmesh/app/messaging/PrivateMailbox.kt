package org.trailmesh.app.messaging

import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.hybrid.HpkeParameters
import com.google.crypto.tink.hybrid.HpkePrivateKey
import com.google.crypto.tink.hybrid.HpkePublicKey
import com.google.crypto.tink.hybrid.subtle.HpkeDecrypt
import com.google.crypto.tink.hybrid.subtle.HpkeEncrypt
import com.google.crypto.tink.subtle.Ed25519Verify
import com.google.crypto.tink.subtle.X25519
import com.google.crypto.tink.util.Bytes
import com.google.crypto.tink.util.SecretBytes
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import org.trailmesh.app.security.ReportSigner

private val suite = HpkeParameters.builder()
    .setKemId(HpkeParameters.KemId.DHKEM_X25519_HKDF_SHA256)
    .setKdfId(HpkeParameters.KdfId.HKDF_SHA256)
    .setAeadId(HpkeParameters.AeadId.CHACHA20_POLY1305)
    .setVariant(HpkeParameters.Variant.NO_PREFIX)
    .build()

private val cardDomain = "TrailMesh/contact/v1".encodeToByteArray()
private val letterDomain = "TrailMesh/letter/v1".encodeToByteArray()
private val random = SecureRandom()
private const val DAY_MS = 86_400_000L
private const val HEADER = 49 // version, destination tag, created and expires (big-endian ms)
private const val OVERHEAD = HEADER + 48 + 64 + 65 // HPKE, signature, kind + ID + secret

internal class ContactCard(encoded: ByteArray) {
    private val raw = encoded.copyOf()
    private val identity: Ed25519Verify
    val encryptionKey: HpkePublicKey
    val tag get() = raw.copyOfRange(65, 97)
    val digest: Bytes
    val fingerprint: String

    init {
        require(raw.size == 161 && raw[0] == 1.toByte())
        identity = Ed25519Verify(raw.copyOfRange(1, 33))
        val fields = raw.copyOf(97)
        verify(raw.copyOfRange(97, 161), cardDomain + fields)
        encryptionKey = HpkePublicKey.create(suite, Bytes.copyFrom(raw.copyOfRange(33, 65)), null)
        digest = Bytes.copyFrom(MessageDigest.getInstance("SHA-256").digest(cardDomain + fields))
        fingerprint = digest.toByteArray().take(10).joinToString("") { "%02X".format(it) }
            .chunked(4).joinToString(" ")
    }

    fun encode() = raw.copyOf()
    fun verify(signature: ByteArray, data: ByteArray) = identity.verify(signature, data)
}

internal class VerifiedContact private constructor(val card: ContactCard) {
    companion object {
        fun confirm(card: ContactCard, comparedCode: String): VerifiedContact {
            require(card.fingerprint == comparedCode)
            return VerifiedContact(card)
        }
    }
}

internal class PrivateMailbox(
    private val signer: ReportSigner,
    privateKey: ByteArray,
    inboxTag: ByteArray,
) {
    val card: ContactCard
    private val key: HpkePrivateKey

    init {
        require(inboxTag.size == 32 && privateKey.size == 32)
        val fields = byteArrayOf(1) + signer.publicKey + X25519.publicFromPrivate(privateKey) + inboxTag
        card = ContactCard(fields + signer.sign(cardDomain + fields))
        key = HpkePrivateKey.create(card.encryptionKey, SecretBytes.copyFrom(privateKey, InsecureSecretKeyAccess.get()))
    }

    class Pending internal constructor(
        val envelope: Bytes,
        val id: Bytes,
        internal val recipient: Bytes,
        internal val secret: Bytes,
    )

    class Received internal constructor(
        val text: String,
        val id: Bytes,
        internal val sender: VerifiedContact,
        internal val secret: Bytes,
    )

    fun send(to: VerifiedContact, text: String, now: Long): Pending {
        val bytes = text.encodeToByteArray(throwOnInvalidSequence = true)
        require(bytes.size in 1..1024)
        val id = Bytes.copyFrom(ByteArray(32).also(random::nextBytes))
        val secret = Bytes.copyFrom(ByteArray(32).also(random::nextBytes))
        val body = byteArrayOf(1) + id.toByteArray() + secret.toByteArray() + bytes
        return Pending(seal(to.card, body, now), id, to.card.digest, secret)
    }

    fun receive(from: VerifiedContact, envelope: Bytes, now: Long): Received {
        val body = open(from.card, envelope, now)
        require(body.size > 65 && body[0] == 1.toByte())
        val text = body.decodeToString(65, body.size, throwOnInvalidSequence = true)
        return Received(text, Bytes.copyFrom(body.copyOfRange(1, 33)), from, Bytes.copyFrom(body.copyOfRange(33, 65)))
    }

    fun receipt(message: Received, now: Long): Bytes {
        val body = byteArrayOf(2) + message.id.toByteArray() + message.secret.toByteArray()
        return seal(message.sender.card, body, now)
    }

    fun receiptId(from: VerifiedContact, envelope: Bytes, now: Long): ByteArray {
        val body = open(from.card, envelope, now)
        require(body.size == 65 && body[0] == 2.toByte())
        return body.copyOfRange(1, 33)
    }

    fun confirm(from: VerifiedContact, envelope: Bytes, pending: Pending, now: Long): MessageDelivery {
        require(from.card.digest == pending.recipient)
        val body = open(from.card, envelope, now)
        val expected = byteArrayOf(2) + pending.id.toByteArray() + pending.secret.toByteArray()
        require(MessageDigest.isEqual(body, expected))
        return MessageDelivery.PENDING.applying(MessageDelivery.Event.VERIFIED_RECIPIENT_RECEIPT)
    }

    private fun seal(to: ContactCard, body: ByteArray, now: Long): Bytes {
        require(now >= 0)
        val header = ByteBuffer.allocate(HEADER).put(1).put(to.tag).putLong(now)
            .putLong(Math.addExact(now, DAY_MS)).array()
        val binding = letterDomain + header + card.digest.toByteArray() + to.digest.toByteArray()
        val signed = signer.sign(binding + body) + body
        return Bytes.copyFrom(header + HpkeEncrypt.create(to.encryptionKey).encrypt(signed, header))
    }

    private fun open(from: ContactCard, envelope: Bytes, now: Long): ByteArray {
        require(envelope.size() in OVERHEAD..OVERHEAD + 1024 && now >= 0)
        val packet = envelope.toByteArray()
        val header = packet.copyOf(HEADER)
        val fields = ByteBuffer.wrap(header)
        require(fields.get() == 1.toByte() && ByteArray(32).also { fields.get(it) }.contentEquals(card.tag))
        val created = fields.long
        val expires = fields.long
        require(created >= 0 && created - now <= 300_000 && expires > now && expires - created in 1..DAY_MS)
        val signed = HpkeDecrypt.create(key).decrypt(packet.copyOfRange(HEADER, packet.size), header)
        val body = signed.copyOfRange(64, signed.size)
        val binding = letterDomain + header + from.digest.toByteArray() + card.digest.toByteArray()
        from.verify(signed.copyOf(64), binding + body)
        return body
    }
}
