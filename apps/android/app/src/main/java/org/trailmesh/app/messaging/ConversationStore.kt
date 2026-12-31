package org.trailmesh.app.messaging

import com.google.crypto.tink.util.Bytes
import com.google.gson.Gson
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class ChatMessage(
    val text: String,
    val time: Long,
    val id: ByteArray,
    val delivery: MessageDelivery? = null,
    private val envelope: ByteArray? = null,
    private val secret: ByteArray? = null,
) {
    fun status(now: Long): MessageDelivery? =
        if (now - time >= 86_400_000L) delivery?.applying(MessageDelivery.Event.LIFETIME_ENDED) else delivery

    fun withEvidence(event: MessageDelivery.Event): ChatMessage {
        require(event == MessageDelivery.Event.CONFIRMATION_LOST || event == MessageDelivery.Event.RELAY_STORED)
        val state = requireNotNull(delivery).applying(event)
        return if (state == delivery) this else ChatMessage(text, time, id, state, envelope, secret)
    }

    fun pending(contact: VerifiedContact) = PrivateMailbox.Pending(
        Bytes.copyFrom(requireNotNull(envelope)), Bytes.copyFrom(id),
        contact.card.digest, Bytes.copyFrom(requireNotNull(secret)),
    )
}

internal class ConversationStore(
    directory: File,
    private val key: SecretKey,
    private val mailbox: PrivateMailbox,
    private val contact: VerifiedContact,
) {
    private val binding = "TrailMesh/chat/v1".encodeToByteArray() +
        mailbox.card.digest.toByteArray() + contact.card.digest.toByteArray()
    private val filename = MessageDigest.getInstance("SHA-256").digest(binding).joinToString("") { "%02x".format(it) }
    private val file = File(directory, "chat-$filename")

    companion object {
        private val lock = Any()
        private val gson = Gson()
    }

    fun load(): List<ChatMessage> = synchronized(lock) {
        if (!file.exists()) return emptyList()
        val data = file.readBytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD(binding)
        val plain = cipher.doFinal(data, 12, data.size - 12)
        gson.fromJson(plain.decodeToString(), Array<ChatMessage>::class.java).toList()
    }

    fun send(text: String, now: Long): List<ChatMessage> = synchronized(lock) {
        require(text.isNotBlank())
        val pending = mailbox.send(contact, text, now)
        save(load() + ChatMessage(text, now, pending.id.toByteArray(), MessageDelivery.PENDING,
            pending.envelope.toByteArray(), pending.secret.toByteArray()))
    }

    fun receive(envelope: Bytes, now: Long): Bytes = synchronized(lock) {
        val message = mailbox.receive(contact, envelope, now)
        val history = load()
        val id = message.id.toByteArray()
        if (history.none { it.delivery == null && it.id.contentEquals(id) }) {
            save(history + ChatMessage(message.text, now, id))
        }
        mailbox.receipt(message, now)
    }

    fun confirm(id: ByteArray, receipt: Bytes, now: Long) = synchronized(lock) {
        val history = load().toMutableList()
        val index = history.indexOfFirst { it.delivery != null && it.id.contentEquals(id) }
        require(index >= 0)
        val item = history[index]
        if (item.delivery != MessageDelivery.DELIVERED) {
            val state = mailbox.confirm(contact, receipt, item.pending(contact), now)
            history[index] = ChatMessage(item.text, item.time, id, state)
            save(history)
        }
    }

    fun record(id: ByteArray, event: MessageDelivery.Event) = synchronized(lock) {
        val history = load().toMutableList()
        val index = history.indexOfFirst { it.delivery != null && it.id.contentEquals(id) }
        if (index < 0) return@synchronized
        val updated = history[index].withEvidence(event)
        if (updated !== history[index]) {
            history[index] = updated
            save(history)
        }
    }

    fun clear() = synchronized(lock) { Files.deleteIfExists(file.toPath()) }

    private fun save(history: List<ChatMessage>): List<ChatMessage> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(binding)
        val sealed = cipher.doFinal(gson.toJson(history).encodeToByteArray())
        val temporary = File.createTempFile("chat-", ".tmp", file.parentFile)
        try {
            FileOutputStream(temporary).use {
                it.write(cipher.iv)
                it.write(sealed)
                it.fd.sync()
            }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
        return history
    }
}
