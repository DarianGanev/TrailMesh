package org.trailmesh.app.persistence

import org.trailmesh.app.protocol.*
import org.trailmesh.app.relevance.*

sealed class StoreOutcome {
    data class Stored(val id: String) : StoreOutcome()

    data class Duplicate(val id: String) : StoreOutcome()

    data class Rejected(val reason: String) : StoreOutcome()
}

enum class StoreFailure {
    CLOCK,
    INVALID_BOUNDS,
    SEEN_WITHOUT_PAYLOAD,
    CORRUPT_STORED_REPORT,
}

class ReportStoreException(val reason: StoreFailure) : Exception("Report store: ${reason.name}")

data class ReportBounds(
    val south: Long = -900_000_000,
    val north: Long = 900_000_000,
    val west: Long = -1_800_000_000,
    val east: Long = 1_800_000_000,
)

data class ReportPageCursor(val observedAt: Long, val id: String)
data class ReportPage(val reports: List<StoredReport>, val nextCursor: ReportPageCursor?, val hasMore: Boolean, val inspectedCount: Int)

data class ReportDraft(
    val category: String,
    val status: String,
    val observedAt: Long,
    val latE7: Long,
    val lonE7: Long,
    val accuracyM: Long,
    val note: String,
    val expiresAt: Long,
    val maxHops: Int = 12,
    val supersedes: String? = null,
)

class StoredReport(
    val bundleID: String,
    val note: String,
    val category: String,
    val status: String,
    val observedAt: Long,
    val admittedAt: Long,
    val expiresAt: Long,
    val effectiveExpiresAt: Long,
    val isLocal: Boolean,
    val maxHops: Int,
    val latE7: Long,
    val lonE7: Long,
    val accuracyM: Long,
    val supersedes: String?,
    val isExpired: Boolean,
    val isQuarantined: Boolean,
    eventID: ByteArray,
    authorKey: ByteArray,
) {
    /** A cached report can age out without another database query. */
    fun isCurrentAt(now: Long) = !isExpired && !isQuarantined && now < effectiveExpiresAt

    private val event = eventID.copyOf()
    private val author = authorKey.copyOf()
    val eventID
        get() = event.copyOf()

    val authorKey
        get() = author.copyOf()
}

data class SavedTestReportEvidence(
    val bundleID: String, val canonicalCoreSHA256: String, val originalWireSHA256: String,
    val observedAt: Long, val isExpired: Boolean, val isQuarantined: Boolean, val remainingHops: Int,
)

class ForwardableReport(val bundleID: String, originalWire: ByteArray) {
    private val wire = originalWire.copyOf()
    val originalWire
        get() = wire.copyOf()
}
