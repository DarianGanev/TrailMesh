package org.trailmesh.app.messaging

import com.google.crypto.tink.subtle.Ed25519Sign
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.trailmesh.app.security.ReportSigner

private const val PREFIX = "trailmesh:contact:1:"
internal val ContactCard.qr: String get() = PREFIX + Base64.getEncoder().encodeToString(encode())

internal fun scanCard(value: String): ContactCard {
    require(value.length == PREFIX.length + 216 && value.startsWith(PREFIX))
    val raw = Base64.getDecoder().decode(value.substring(PREFIX.length))
    return ContactCard(raw).also { require(it.qr == value) }
}

internal class ContactBook private constructor(
    private val keys: ByteArray,
    val contacts: Map<String, VerifiedContact>,
) {
    val mailbox = PrivateMailbox(object : ReportSigner {
        private val seed = keys.copyOf(32)
        override val publicKey = Ed25519Sign.KeyPair.newKeyPairFromSeed(seed).publicKey
        override fun sign(message: ByteArray) = Ed25519Sign(seed).sign(message)
    }, keys.copyOfRange(32, 64), keys.copyOfRange(64, 96))

    fun checkCard(card: ContactCard) {
        require(card.digest != mailbox.card.digest) { "This is your own code." }
        require(contacts.values.none { it.card.digest == card.digest }) { "This contact is already saved." }
        val signingKey = card.encode().copyOf(33)
        require(contacts.values.none { it.card.encode().copyOf(33).contentEquals(signingKey) }) {
            "This contact’s keys changed. Check with them in person, remove the old contact and scan again."
        }
    }

    fun add(name: String, card: ContactCard, comparedCode: String): ContactBook {
        checkCard(card)
        val label = name.trim()
        require(label.length in 1..48 && label.none { it.isISOControl() }) { "Enter a name up to 48 characters." }
        require(contacts.keys.none { it.equals(label, ignoreCase = true) }) {
            "That name has a different code. Verify the change in person before removing the old contact."
        }
        return ContactBook(keys, contacts + (label to VerifiedContact.confirm(card, comparedCode)))
    }

    fun remove(name: String) = ContactBook(keys, contacts - name)

    fun seal(key: SecretKey): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.write(keys)
            out.writeInt(contacts.size)
            contacts.forEach { (name, contact) ->
                out.writeUTF(name)
                out.write(contact.card.encode())
            }
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.iv + cipher.doFinal(buffer.toByteArray())
    }

    companion object {
        fun create() = ContactBook(ByteArray(96).also(SecureRandom()::nextBytes), emptyMap())

        fun open(key: SecretKey, bytes: ByteArray): ContactBook {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
            val data = cipher.doFinal(bytes, 12, bytes.size - 12)
            return DataInputStream(ByteArrayInputStream(data)).use { input ->
                val keys = ByteArray(96).also(input::readFully)
                val saved = mutableMapOf<String, VerifiedContact>()
                repeat(input.readInt()) {
                    val name = input.readUTF()
                    val card = ContactCard(ByteArray(161).also(input::readFully))
                    saved[name] = VerifiedContact.confirm(card, card.fingerprint)
                }
                check(input.available() == 0)
                ContactBook(keys, saved)
            }
        }
    }
}
