package org.trailmesh.app.persistence

import android.database.Cursor
import org.trailmesh.app.protocol.*
import org.trailmesh.app.relevance.*

internal data class CheckedReport(
    val verified: VerifiedReport,
    val report: StoredReport,
    val remainingHops: Int,
)

internal fun verified(c: Cursor, now: Long): CheckedReport {
    try {
        fun column(name: String, type: Int): Int {
            val i = c.getColumnIndexOrThrow(name)
            require(c.getType(i) == type)
            return i
        }
        fun text(name: String) = c.getString(column(name, Cursor.FIELD_TYPE_STRING))
        fun number(name: String) = c.getLong(column(name, Cursor.FIELD_TYPE_INTEGER))
        fun bytes(name: String) = c.getBlob(column(name, Cursor.FIELD_TYPE_BLOB))
        val id = text("bundle_id")
        val admitted = number("admitted_at_ms")
        val expiry = number("expires_at_ms")
        val local = number("local_expiry_ms")
        require(
            admitted in 0..ReportJSON.SAFE_INTEGER &&
                local >= admitted &&
                local == minOf(expiry, admitted + 259_200_000)
        )
        val v =
            requireNotNull(ReportAdmission.validate(bytes("original_wire"), admitted).verified)
        val remaining =
            if (c.isNull(c.getColumnIndexOrThrow("remaining_hops"))) v.maxHops
            else number("remaining_hops").also { require(it in 0..v.maxHops.toLong()) }.toInt()
        val p = v.report
        require(
            v.bundleID == id &&
                v.canonicalCore.contentEquals(bytes("canonical_core")) &&
                v.signature.contentEquals(bytes("signature")) &&
                v.authorKey.contentEquals(bytes("author_key"))
        )
        require(
            v.createdAt == number("created_at_ms") &&
                v.expiresAt == expiry &&
                v.maxHops.toLong() == number("max_hops") &&
                p.eventID.contentEquals(bytes("event_id"))
        )
        require(
            p.category == text("category") &&
                p.status == text("status") &&
                p.note.toByteArray(Charsets.UTF_8).contentEquals(bytes("note"))
        )
        require(
            p.observedAt == number("observed_at_ms") &&
                p.latE7 == number("lat_e7") &&
                p.lonE7 == number("lon_e7") &&
                p.accuracyM == number("accuracy_m")
        )
        val supersedes =
            if (c.isNull(c.getColumnIndexOrThrow("supersedes"))) null else text("supersedes")
        require(supersedes == p.supersedes)
        val q = number("quarantined") == 1L
        val isLocal = number("is_local")
        require(isLocal in 0L..1L)
        return CheckedReport(
            v,
            StoredReport(
                id,
                p.note,
                p.category,
                p.status,
                p.observedAt,
                admitted,
                expiry,
                local,
                isLocal == 1L,
                v.maxHops,
                p.latE7,
                p.lonE7,
                p.accuracyM,
                p.supersedes,
                q || now >= local,
                q,
                p.eventID,
                v.authorKey,
            ),
            remaining,
        )
    } catch (_: Exception) {
        throw ReportStoreException(StoreFailure.CORRUPT_STORED_REPORT)
    }
}
