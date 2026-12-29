package org.trailmesh.app.messaging

internal class EncounterSchedule {
    private val retryAt = mutableMapOf<String, Long>()
    private var peer: String? = null
    private var deadline = 0L
    private var connected = false

    fun available(name: String, now: Long) = peer == null && now >= (retryAt[name] ?: 0L)

    fun begin(name: String, now: Long) {
        peer = name
        deadline = now + 30_000
    }

    fun activity(now: Long) {
        connected = true
        deadline = now + 20_000
    }

    fun timedOut(now: Long) = peer != null && now >= deadline

    fun finish(now: Long) {
        retryAt.entries.removeAll { it.value <= now }
        peer?.let { retryAt[it] = now + if (connected) 45_000 else 8_000 }
        connected = false
        peer = null
    }
}
