package org.trailmesh.app.messaging

import android.content.Context
import android.util.AtomicFile
import java.io.File
import org.trailmesh.app.security.AndroidWrappingKeys

internal class ContactStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "contacts.v1"))
    private val keys = AndroidWrappingKeys("org.trailmesh.app.contacts.v1")

    companion object {
        private val lock = Any()
    }

    fun load(): ContactBook = synchronized(lock) {
        if (file.baseFile.exists()) return ContactBook.open(keys.loadExisting(), file.readFully())
        val book = ContactBook.create()
        write(book.seal(keys.createNew()))
        book
    }

    fun update(expected: ContactBook, change: (ContactBook) -> ContactBook): ContactBook = synchronized(lock) {
        val key = keys.loadExisting()
        val current = ContactBook.open(key, file.readFully())
        check(current.mailbox.card.digest == expected.mailbox.card.digest)
        check(current.contacts.mapValues { it.value.card.digest } == expected.contacts.mapValues { it.value.card.digest })
        val next = change(current)
        write(next.seal(key))
        next
    }

    fun history(book: ContactBook, contact: VerifiedContact): ConversationStore = synchronized(lock) {
        val current = load()
        check(current.mailbox.card.digest == book.mailbox.card.digest)
        check(current.contacts.values.any { it.card.digest == contact.card.digest })
        ConversationStore(requireNotNull(file.baseFile.parentFile), keys.loadExisting(), book.mailbox, contact)
    }

    fun relay(): PrivateRelay = synchronized(lock) {
        val current = load()
        val directory = requireNotNull(file.baseFile.parentFile)
        val key = keys.loadExisting()
        PrivateRelay(directory, key, current.mailbox, current.contacts.values.associateWith {
            ConversationStore(directory, key, current.mailbox, it)
        })
    }

    private fun write(bytes: ByteArray) {
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
        check(file.readFully().contentEquals(bytes))
    }
}
