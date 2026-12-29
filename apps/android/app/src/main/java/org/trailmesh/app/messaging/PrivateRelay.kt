package org.trailmesh.app.messaging

import com.google.crypto.tink.subtle.Ed25519Sign
import com.google.crypto.tink.subtle.Ed25519Verify
import com.google.crypto.tink.util.Bytes
import com.google.gson.Gson
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val domain = "TrailMesh/relay/v1".encodeToByteArray()
private const val LIMIT = 128
private const val MAX_CARRIED = 64
private const val MAX_LETTERS = 96 // Leave room for receipts even when the local outbox is full.
private const val DAY = 86_400_000L
private fun digest(data: ByteArray) = Bytes.copyFrom(MessageDigest.getInstance("SHA-256").digest(data))

private class Parcel(
    val signed: ByteArray,
    var copies: Int,
    val grant: ByteArray? = null,
    var active: Boolean = true,
    val origin: Boolean = false,
    val replyTo: ByteArray? = null,
) {
    val letter get() = signed.copyOfRange(96, signed.size)
    val id get() = digest(letter)
    val target get() = signed.copyOfRange(97, 129)
    val expires get() = ByteBuffer.wrap(signed, 137, 8).long

    fun validate(now: Long) {
        require(signed.size in 322..1346 && signed[96] == 1.toByte())
        val created = ByteBuffer.wrap(signed, 129, 8).long
        require(created >= 0 && created <= now + 300_000 && expires > now && expires - created == DAY)
        Ed25519Verify(signed.copyOf(32)).verify(signed.copyOfRange(32, 96), domain + letter)
    }

    companion object {
        fun create(packet: ByteArray, origin: Boolean = false, replyTo: ByteArray? = null): Parcel {
            val pair = Ed25519Sign.KeyPair.newKeyPair()
            val signature = Ed25519Sign(pair.privateKey).sign(domain + packet)
            return Parcel(pair.publicKey + signature + packet, 8, origin = origin, replyTo = replyTo)
        }
    }
}

internal class PrivateRelay(
    directory: File,
    private val key: SecretKey,
    private val mailbox: PrivateMailbox,
    private val chats: Map<VerifiedContact, ConversationStore>,
) {
    private val file = File(directory, "private-relay.v1")
    private val random = SecureRandom()
    private val gson = Gson()
    private val parcels = mutableListOf<Parcel>()
    private val outgoing = mutableMapOf<Bytes, Pair<ConversationStore, ByteArray>>()
    private val tag = mailbox.card.tag

    fun open(now: Long) {
        if (file.exists()) {
            val bytes = file.readBytes()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
            cipher.updateAAD(domain + tag)
            val data = cipher.doFinal(bytes, 12, bytes.size - 12)
            parcels.addAll(gson.fromJson(data.decodeToString(), Array<Parcel>::class.java))
        }
        val pending = mutableMapOf<Bytes, ByteArray>()
        for ((peer, chat) in chats) {
            for (item in chat.load()) {
                if (item.delivery == null || item.delivery == MessageDelivery.DELIVERED) continue
                // A receipt created near expiry can still arrive during its own 24-hour lifetime.
                if (now - item.time >= 2 * DAY) continue
                val packet = item.pending(peer).envelope.toByteArray()
                val id = digest(packet)
                if (item.status(now) != MessageDelivery.EXPIRED) pending[id] = packet
                outgoing[id] = chat to item.id
            }
        }
        parcels.removeAll { !it.active || it.expires <= now || (it.origin && it.id !in pending) }
        for ((id, packet) in pending) {
            if (parcels.size >= LIMIT || parcels.count { it.replyTo == null } >= MAX_LETTERS) break
            if (parcels.none { it.id == id }) parcels.add(Parcel.create(packet, origin = true))
        }
        save()
    }

    fun hello(now: Long): ByteArray {
        val known = parcels.filter { it.expires > now && it.active }
        val buffer = ByteBuffer.allocate(33 + 32 * known.size)
        buffer.put(0).put(tag)
        known.forEach { buffer.put(it.id.toByteArray()) }
        return buffer.array()
    }

    inner class Link {
        private var peer: ByteArray? = null
        private val known = mutableSetOf<Bytes>()
        private val offered = mutableMapOf<Bytes, Bytes>()
        private val accepted = mutableMapOf<Bytes, Bytes>()
        private val committing = mutableMapOf<Bytes, Bytes>()
        private var remaining = 256

        fun receive(frame: ByteArray, now: Long): List<ByteArray> {
            require(remaining-- > 0 && frame.isNotEmpty())
            if (frame[0] == 0.toByte()) {
                require(peer == null && frame.size in 33..4129 && frame.size % 32 == 1)
                peer = frame.copyOfRange(1, 33)
                for (offset in 33 until frame.size step 32) known.add(Bytes.copyFrom(frame, offset, 32))
                return offers(now)
            }
            require(peer != null && frame.size >= 17)
            val grant = Bytes.copyFrom(frame, 1, 16)
            when (frame[0].toInt()) {
                1 -> {
                    require(frame.size in 340..1364)
                    val copies = frame[17].toInt()
                    require(copies in listOf(0, 1, 2, 4))
                    val item = Parcel(frame.copyOfRange(18, frame.size), copies, grant.toByteArray(), active = false)
                    item.validate(now)
                    known.add(item.id)
                    if (item.target.contentEquals(tag)) {
                        require(copies == 0)
                        deliver(item, now)
                        return offers(now)
                    }
                    require(copies > 0)
                    if (accepted[grant] != item.id) {
                        if (parcels.size >= LIMIT || parcels.any { it.id == item.id } ||
                            parcels.count { it.replyTo == null } >= MAX_LETTERS ||
                            parcels.count { !it.origin && it.replyTo == null } >= MAX_CARRIED) return emptyList()
                        parcels.add(item)
                        save()
                        accepted[grant] = item.id
                    }
                    return listOf(byteArrayOf(2) + grant.toByteArray())
                }
                2 -> {
                    require(frame.size == 17)
                    val id = offered[grant] ?: return emptyList()
                    committing[grant] = id
                    return listOf(byteArrayOf(3) + grant.toByteArray())
                }
                3 -> {
                    require(frame.size == 17)
                    val id = accepted.remove(grant) ?: return emptyList()
                    val parcel = parcels.firstOrNull { it.id == id && it.expires > now } ?: return emptyList()
                    parcel.active = true
                    save()
                    return listOf(byteArrayOf(4) + grant.toByteArray())
                }
                4 -> {
                    require(frame.size == 17)
                    val id = committing.remove(grant) ?: return emptyList()
                    outgoing[id]?.let { (chat, message) ->
                        chat.record(message, MessageDelivery.Event.RELAY_STORED)
                    }
                }
                else -> throw IllegalArgumentException()
            }
            return emptyList()
        }

        fun offers(now: Long): List<ByteArray> {
            val destination = peer ?: return emptyList()
            val frames = mutableListOf<ByteArray>()
            for (item in parcels.sortedByDescending { it.target.contentEquals(destination) }) {
                if (frames.size == 16) break
                if (!item.active || item.expires <= now || item.id in known) continue
                val direct = item.target.contentEquals(destination)
                if (!direct && (item.copies < 2 || offered.size >= 32)) continue
                val grant = ByteArray(16).also(random::nextBytes)
                val count = if (direct) 0 else item.copies / 2
                if (!direct) {
                    item.copies -= count
                    offered[Bytes.copyFrom(grant)] = item.id
                }
                // Persist uncertainty before releasing the offer, including across a process crash.
                outgoing[item.id]?.let { (chat, message) ->
                    chat.record(message, MessageDelivery.Event.CONFIRMATION_LOST)
                }
                known.add(item.id)
                frames.add(byteArrayOf(1) + grant + byteArrayOf(count.toByte()) + item.signed)
            }
            if (frames.isNotEmpty()) save()
            return frames
        }
    }

    private fun deliver(item: Parcel, now: Long) {
        if (parcels.any { it.replyTo?.contentEquals(item.id.toByteArray()) == true }) return
        val packet = Bytes.copyFrom(item.letter)
        for ((peer, chat) in chats) {
            try {
                if (item.letter.size == 226) {
                    val id = mailbox.receiptId(peer, packet, now)
                    val source = outgoing.entries.firstOrNull { it.value.first === chat && it.value.second.contentEquals(id) } ?: return
                    chat.confirm(id, packet, now)
                    parcels.removeAll { it.id == source.key }
                    outgoing.remove(source.key)
                } else {
                    if (parcels.size >= LIMIT) return
                    val receipt = chat.receive(packet, now)
                    parcels.add(Parcel.create(receipt.toByteArray(), replyTo = item.id.toByteArray()))
                }
                save()
                return
            } catch (_: GeneralSecurityException) {
                continue
            } catch (_: IllegalArgumentException) {
                continue
            }
        }
    }

    private fun save() {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(domain + tag)
        val data = cipher.doFinal(gson.toJson(parcels).encodeToByteArray())
        val temp = File.createTempFile("relay-", ".tmp", file.parentFile)
        try {
            FileOutputStream(temp).use {
                it.write(cipher.iv)
                it.write(data)
                it.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }
}
