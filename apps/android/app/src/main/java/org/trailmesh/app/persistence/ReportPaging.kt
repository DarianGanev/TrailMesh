package org.trailmesh.app.persistence

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase

internal val reportIDPattern = Regex("[0-9a-f]{64}")

private const val KEYS = "SELECT observed_at_ms,bundle_id FROM reports INDEXED BY reports_observation_page"
private const val ORDER = "ORDER BY observed_at_ms DESC,bundle_id ASC LIMIT ?"

internal fun SupportSQLiteDatabase.reportKeys(after: ReportPageCursor?, count: Int): List<ReportPageCursor> {
    val keys = mutableListOf<ReportPageCursor>()
    fun collect(sql: String, args: Array<Any?>) {
        query(sql, args).use { rows ->
            while (rows.moveToNext()) {
                if (rows.getType(0) != Cursor.FIELD_TYPE_INTEGER || rows.getType(1) != Cursor.FIELD_TYPE_STRING) {
                    throw ReportStoreException(StoreFailure.CORRUPT_STORED_REPORT)
                }
                keys.add(ReportPageCursor(rows.getLong(0), rows.getString(1)))
            }
        }
    }

    if (after == null) {
        collect("$KEYS $ORDER", arrayOf(count))
    } else {
        // Two index seeks avoid scanning earlier pages when many reports share a timestamp.
        collect(
            "$KEYS WHERE observed_at_ms=? AND bundle_id>? ORDER BY bundle_id ASC LIMIT ?",
            arrayOf(after.observedAt, after.id, count),
        )
        if (keys.size < count) {
            collect("$KEYS WHERE observed_at_ms<? $ORDER", arrayOf(after.observedAt, count - keys.size))
        }
    }
    return keys
}

internal fun SupportSQLiteDatabase.readExchangeCursor(): String? =
    query("SELECT singleton,after_id FROM exchange_cursor").use { row ->
        if (!row.moveToFirst()) return@use null
        if (row.getType(0) != Cursor.FIELD_TYPE_INTEGER || row.getInt(0) != 1) {
            throw ReportStoreException(StoreFailure.CORRUPT_STORED_REPORT)
        }
        if (!row.isNull(1) && (row.getType(1) != Cursor.FIELD_TYPE_STRING || !row.getString(1).matches(reportIDPattern))) {
            throw ReportStoreException(StoreFailure.CORRUPT_STORED_REPORT)
        }
        val cursor = if (row.isNull(1)) null else row.getString(1)
        if (row.moveToNext()) throw ReportStoreException(StoreFailure.CORRUPT_STORED_REPORT)
        cursor
    }

internal fun SupportSQLiteDatabase.saveExchangeCursor(cursor: String?, hasMore: Boolean) {
    require(cursor == null || cursor.matches(reportIDPattern))
    execSQL(
        "INSERT OR REPLACE INTO exchange_cursor VALUES(1,?)",
        arrayOf<Any?>(if (hasMore) cursor else null),
    )
}
