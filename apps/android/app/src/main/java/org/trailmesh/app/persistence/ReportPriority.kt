package org.trailmesh.app.persistence

import org.trailmesh.app.relevance.*

internal object ReportPriority {
    const val reserveBytes = 16 * 1024
    const val warningWindow = 900_000L

    fun warning(category: String, status: String) = when (category) {
        "weather" -> status == "storm"
        "trail" -> status == "blocked" || status == "icy"
        "obstruction" -> status == "blocked"
        else -> false
    }

    // One hop permits terminal saves only. Each additional level doubles the carrier budget.
    fun offer(hops: Int) = minOf(hops, 4)
    fun retain(offered: Int) = maxOf(1, offered - 1)

    fun rank(report: StoredReport, context: RelevanceContext?, now: Long): Long {
        val age = (now - report.observedAt).coerceAtLeast(0)
        if (age < warningWindow && warning(report.category, report.status)) return age + 2_700_000
        if (context?.prioritizeNear != true) return age
        val inner = RelevanceContext(
            manualArea = context.manualArea?.let { it.copy(radiusM = maxOf(100L, it.radiusM / 4)) },
            route = context.route?.let { Route(it.points, maxOf(100L, it.corridorM / 4)) },
        )
        val candidate = RelevantReport(report.bundleID, report.observedAt, report.effectiveExpiresAt,
            GeoPoint(report.latE7, report.lonE7))
        return if (RelevancePolicy.evaluate(candidate, inner, now) == RelevanceDecision.eligible)
            age + 120_000 else age
    }
}
