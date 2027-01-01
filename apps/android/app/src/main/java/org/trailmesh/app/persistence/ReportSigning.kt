package org.trailmesh.app.persistence

import org.trailmesh.app.protocol.ReportAdmission
import org.trailmesh.app.protocol.ReportJSON
import org.trailmesh.app.security.ReportSigner

internal fun ReportDraft.signedWire(signer: ReportSigner, created: Long): ByteArray? {
    fun text(value: String) = ReportJSON.StringValue(value)
    fun number(value: Long) = ReportJSON.IntegerValue(value)
    fun randomToken() =
        ReportAdmission.encode(
            ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        )
    val body =
        ReportJSON.ObjectValue(
            mapOf(
                "event_id" to text(randomToken()),
                "category" to text(category),
                "status" to text(status),
                "observed_at_ms" to number(observedAt),
                "lat_e7" to number(latE7),
                "lon_e7" to number(lonE7),
                "accuracy_m" to number(accuracyM),
                "note" to text(note),
                "supersedes" to
                    (supersedes?.let { text(it) } ?: ReportJSON.NullValue),
            )
        )
    val core =
        ReportJSON.ObjectValue(
            mapOf(
                "protocol" to text("trailmesh"),
                "version" to number(1),
                "kind" to text("report"),
                "author_key" to text(ReportAdmission.encode(signer.publicKey)),
                "nonce" to text(randomToken()),
                "created_at_ms" to number(created),
                "expires_at_ms" to number(expiresAt),
                "max_hops" to number(maxHops.toLong()),
                "body" to body,
            )
        )
    val canonical =
        try {
            ReportAdmission.validateCoreFields(core)
            core.canonicalBytes()
        } catch (_: IllegalArgumentException) {
            return null
        } catch (_: IllegalStateException) {
            return null
        }
    val id =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest("TrailMesh/id/v1\n".toByteArray() + canonical)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    val signature = signer.sign("TrailMesh/core/v1\n".toByteArray() + canonical)
    return ReportJSON.ObjectValue(
        mapOf(
            "core" to core,
            "bundle_id" to text(id),
            "signature" to text(ReportAdmission.encode(signature)),
        )
    ).canonicalBytes()
}
