package org.trailmesh.app.maps

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.trailmesh.app.AtlasPalette
import org.trailmesh.app.AtlasUi
import org.trailmesh.app.R
import org.trailmesh.app.persistence.DiagnosticReportFixture
import org.trailmesh.app.persistence.ReportBounds
import org.trailmesh.app.persistence.ReportPage
import org.trailmesh.app.persistence.ReportPageCursor
import org.trailmesh.app.persistence.ReportRepository
import org.trailmesh.app.persistence.ReportStoreException
import org.trailmesh.app.persistence.StoreFailure
import org.trailmesh.app.persistence.StoredReport
import org.trailmesh.app.session.ProductReportAccess
import org.trailmesh.app.session.ReportSessionCoordinator

internal data class ReportPoint(val point: MapPoint, val accuracyM: Long)

internal class FieldReports(
    internal val activity: Activity,
    internal val atlas: AtlasUi,
    internal val scope: CoroutineScope,
    internal val chooseMapPoint: ((ReportPoint) -> Unit, () -> Unit) -> Unit,
    internal val currentLocation: ((ReportPoint?) -> Unit) -> Unit,
    private val centerOn: (MapPoint) -> Unit,
    internal val saved: () -> Unit,
    private val covered: (MapPoint) -> Boolean,
) {
    private val palette = AtlasPalette(activity)
    internal val INK get() = palette.ink
    internal val ACCENT get() = if (palette.dark) palette.ink else palette.action
    internal val TINT get() = palette.tinted
    internal val LINE get() = palette.line
    internal val application = activity.applicationContext
    internal var saving = false
    private val activeReports = mutableMapOf<Dialog, () -> Unit>()

    fun refreshOpenReports() {
        activeReports.toMap().forEach { (dialog, refresh) ->
            if (dialog.isShowing) refresh()
        }
    }

    fun close() {
        activeReports.keys.toList().forEach { it.dismiss() }
        activeReports.clear()
    }

    internal suspend fun <T> withRepository(block: suspend (ReportRepository) -> T): T =
        withContext(Dispatchers.IO) {
            // Open and close before returning across the dispatcher boundary, where an already
            // opened repository could otherwise be lost to prompt cancellation.
            val repository = ProductReportAccess.open(application)
            try { block(repository) } finally { repository.close() }
        }

    private fun registerRefresh(dialog: Dialog, refresh: () -> Unit, cleanup: () -> Unit): () -> Unit {
        activeReports[dialog] = refresh
        return {
            activeReports.remove(dialog)
            cleanup()
        }
    }

    suspend fun page(bounds: ReportBounds, history: Boolean = false, cursor: ReportPageCursor? = null): ReportPage =
        withRepository { it.reportPage(System::currentTimeMillis, bounds, history, cursor, limit = 32) }

    fun fieldRows(rows: List<StoredReport>): List<StoredReport> = rows.filterNot {
        DiagnosticReportFixture.matches(it) || !covered(MapPoint(it.latE7, it.lonE7))
    }

    suspend fun mapRows(bounds: ReportBounds): List<StoredReport> =
        withRepository { repository ->
            collectCurrentMapReports(covered = covered) { cursor ->
                repository.reportPage(System::currentTimeMillis, bounds, after = cursor, limit = 32)
            }
        }

    fun show(
        bounds: ReportBounds,
        withoutMap: (() -> Unit)? = null,
        initialExpired: Boolean = false,
        initialPage: ReportPageCursor? = null,
    ) {
        val panel = atlas.column()
        val filters = LinearLayout(activity).apply {
            background = InsetDrawable(atlas.surface(TINT, 28), 0, 0, 0, 0)
            setPadding(atlas.dp(4), 0, atlas.dp(4), 0)
        }
        val rows = atlas.column()
        var history = false
        var next: ReportPageCursor? = null
        var currentPage: ReportPageCursor? = null
        var loading: Job? = null
        var displayGeneration = 0
        var storageBusy = false
        var clockRecoveryNeeded = false
        val sheet = atlas.sheet("Trail reports")
        val dialog = sheet.dialog
        val storage = atlas.column().apply { visibility = View.GONE }
        val storageMessage = text("").apply { visibility = View.GONE }
        val recoverClock = atlas.button("Recover after a clock change", primary = true) {}
        val removeExpired = atlas.secondaryButton("Remove expired reports", destructive = true) {}.apply {
            setLeadingIcon(R.drawable.ic_report_trash, textColors)
            background = controlBackground(Color.TRANSPARENT, 8)
            setPaddingRelative(atlas.dp(8), atlas.dp(8), atlas.dp(8), atlas.dp(8))
        }
        fun updateStorage() {
            recoverClock.visibility = if (clockRecoveryNeeded) View.VISIBLE else View.GONE
            recoverClock.isEnabled = !storageBusy
            removeExpired.isEnabled = !storageBusy && !clockRecoveryNeeded
        }
        sheet.content(panel)
        sheet.disclosure("Online reports", onlineReports(activity, atlas, scope) {
            refreshOpenReports()
            saved()
        })
        val storageDisclosure = sheet.disclosure("Report storage", storage)
        sheet.footer(atlas.button(if (withoutMap == null) "Leave a report" else "Browse offline maps", primary = true) {
            dialog.dismiss()
            if (withoutMap == null) newReport() else withoutMap()
        })

        fun load(cursor: ReportPageCursor? = null) {
            currentPage = cursor
            val generation = ++displayGeneration
            loading?.cancel()
            next = null
            rows.removeAllViews()
            rows.addView(text("Loading reports..."))
            loading = scope.launch {
                try {
                    val reportPage = page(bounds, history, cursor)
                    if (!dialog.isShowing || generation != displayGeneration) return@launch
                    clockRecoveryNeeded = false
                    updateStorage()
                    val candidates = fieldRows(reportPage.reports)
                    next = reportPage.nextCursor.takeIf { reportPage.hasMore }
                    do {
                        val now = System.currentTimeMillis()
                        val reports = candidates.filter { it.isCurrentAt(now) != history }
                        rows.removeAllViews()
                        if (reports.isEmpty()) {
                            rows.addView(text(if (reportPage.hasMore) "No matching reports on this page."
                                else if (history) "No expired reports here." else "No recent reports here yet.").apply {
                                setPadding(0, atlas.dp(12), 0, atlas.dp(6))
                            })
                            if (!history && !reportPage.hasMore && withoutMap == null) {
                                rows.addView(atlas.text("Share trail or water conditions when you have something to add.", 15f, atlas.muted))
                            }
                        }
                        for ((index, report) in reports.withIndex()) {
                            rows.addView(atlas.detailRow(
                                categoryName(report.category), subtitle = display(report.status),
                                icon = R.drawable.ic_atlas_reports, detail = age(report.observedAt),
                            ) {
                                val wasExpired = history
                                val pageCursor = currentPage
                                dialog.dismiss()
                                details(report, showOnMap = withoutMap == null, back = {
                                    show(bounds, withoutMap, wasExpired, pageCursor)
                                })
                            })
                            if (index < reports.lastIndex) rows.addView(
                                View(activity).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(-1, atlas.dp(1)),
                            )
                        }
                        if (next != null) rows.addView(action("More reports") { load(next) })
                        val expiry = candidates.filter { it.isCurrentAt(now) }
                            .minOfOrNull { it.effectiveExpiresAt } ?: break
                        delay((expiry - now).coerceAtLeast(1L))
                    } while (dialog.isShowing && generation == displayGeneration)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (!dialog.isShowing || generation != displayGeneration) return@launch
                    clockRecoveryNeeded = (error as? ReportStoreException)?.reason == StoreFailure.CLOCK
                    if (clockRecoveryNeeded && storage.visibility != View.VISIBLE) storageDisclosure.performClick()
                    updateStorage()
                    rows.removeAllViews()
                    rows.addView(text(readError(error)))
                    rows.addView(action("Try again") { load(cursor) })
                }
            }
        }

        val recent = reportFilter("Recent")
        val older = reportFilter("Expired")
        fun selectHistory(showHistory: Boolean, cursor: ReportPageCursor? = null) {
            history = showHistory
            filterAppearance(recent, !showHistory)
            filterAppearance(older, showHistory)
            load(cursor)
        }
        recent.setOnClickListener { selectHistory(false) }
        older.setOnClickListener { selectHistory(true) }
        filters.addView(recent, LinearLayout.LayoutParams(0, -2, 1f))
        filters.addView(older, LinearLayout.LayoutParams(0, -2, 1f))
        panel.addView(filters, LinearLayout.LayoutParams(-1, -2))
        panel.addView(rows)
        fun confirmStorage(recover: Boolean) {
            val title = if (recover) "Recover after a clock change" else "Remove expired reports"
            val body = if (recover) {
                "Check your phone’s date and time first. Recovery holds previously saved reports so they cannot reappear as current."
            } else {
                "Check that your phone’s date and time are correct. This removes eligible expired reports from this phone."
            }
            AlertDialog.Builder(activity).setTitle(title).setMessage(body)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Confirm") { _, _ ->
                    storageBusy = true
                    updateStorage()
                    storageMessage.visibility = View.VISIBLE
                    storageMessage.text = "Updating report storage…"
                    scope.launch {
                        try {
                            val count = withRepository {
                                if (recover) it.recoverClockAfterUserConfirmation(System::currentTimeMillis)
                                else it.reclaimExpiredReportsAfterUserConfirmation(System::currentTimeMillis)
                            }
                            storageMessage.text = if (recover) "Report clock recovered."
                                else if (count == 0) "No expired reports to remove."
                                else if (count == 1) "Removed 1 expired report." else "Removed $count expired reports."
                            saved()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            storageMessage.text = readError(error)
                            clockRecoveryNeeded = (error as? ReportStoreException)?.reason == StoreFailure.CLOCK
                        } finally {
                            storageBusy = false
                            updateStorage()
                        }
                    }
                }.show()
        }
        recoverClock.setOnClickListener { confirmStorage(recover = true) }
        removeExpired.setOnClickListener { confirmStorage(recover = false) }
        storage.addView(recoverClock, LinearLayout.LayoutParams(-2, -2).apply { topMargin = atlas.dp(6) })
        storage.addView(removeExpired, LinearLayout.LayoutParams(-1, -2).apply { topMargin = atlas.dp(6) })
        storage.addView(storageMessage)
        updateStorage()
        sheet.show(registerRefresh(dialog, { load(currentPage) }, { loading?.cancel() }))
        selectHistory(initialExpired, initialPage)
    }

    fun showScoped(
        title: String,
        bounds: ReportBounds,
        includes: (MapPoint) -> Boolean,
        back: () -> Unit,
        cursor: ReportPageCursor? = null,
    ) {
        val sheet = atlas.sheet(title, back = back, translucent = false)
        val rows = atlas.column().apply { addView(text("Loading reports…")) }
        var loading: Job? = null
        sheet.content(rows)

        fun load() {
            loading?.cancel()
            rows.removeAllViews()
            rows.addView(text("Loading reports…"))
            loading = scope.launch {
                try {
                    val result = page(bounds, cursor = cursor)
                    val candidates = withContext(Dispatchers.Default) {
                        fieldRows(result.reports).filter { includes(MapPoint(it.latE7, it.lonE7)) }
                    }
                    if (!sheet.dialog.isShowing) return@launch
                    do {
                        val now = System.currentTimeMillis()
                        val reports = candidates.filter { it.isCurrentAt(now) }
                        rows.removeAllViews()
                        if (reports.isEmpty()) {
                            rows.addView(text(if (result.hasMore) "No matching reports on this page."
                                else "No recent reports here."))
                        }
                        for (report in reports) {
                            rows.addView(atlas.detailRow(
                                categoryName(report.category), subtitle = display(report.status),
                                icon = R.drawable.ic_atlas_reports, detail = age(report.observedAt),
                            ) {
                                sheet.dialog.dismiss()
                                details(report, back = { showScoped(title, bounds, includes, back, cursor) })
                            })
                        }
                        result.nextCursor?.takeIf { result.hasMore }?.let { next ->
                            rows.addView(atlas.secondaryButton("More reports") {
                                sheet.dialog.dismiss()
                                showScoped(title, bounds, includes, back, next)
                            })
                        }
                        sheet.refreshSize()
                        val expiry = reports.minOfOrNull { it.effectiveExpiresAt } ?: break
                        delay((expiry - now).coerceAtLeast(1L))
                    } while (sheet.dialog.isShowing)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (!sheet.dialog.isShowing) return@launch
                    rows.removeAllViews()
                    rows.addView(text(readError(error)))
                    rows.addView(atlas.secondaryButton("Try again", action = ::load))
                    sheet.refreshSize()
                }
            }
        }

        sheet.show(registerRefresh(sheet.dialog, ::load, { loading?.cancel() }))
        load()
    }

    fun details(
        report: StoredReport,
        showOnMap: Boolean = true,
        back: (() -> Unit)? = null,
        fromMap: Boolean = false,
        onClosed: () -> Unit = {},
    ) {
        val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        val location = if (report.accuracyM == 0L) "Accuracy unavailable" else "About ${report.accuracyM} m accuracy"
        val status = atlas.text("", 15f, atlas.muted).apply { setLineSpacing(atlas.dp(2).toFloat(), 1f) }
        fun updateStatus(now: Long = System.currentTimeMillis()) {
            val observed = "Observed ${age(report.observedAt).replaceFirstChar { it.lowercase() }}"
            status.text = when {
                report.isQuarantined -> "Archived after a phone clock correction."
                report.isCurrentAt(now) -> {
                    val expiry = DateUtils.getRelativeTimeSpanString(report.effectiveExpiresAt, now, DateUtils.MINUTE_IN_MILLIS)
                        .toString().replaceFirstChar { it.lowercase() }
                    "$observed\nExpires $expiry"
                }
                else -> "$observed\nExpired report"
            }
        }
        updateStatus()
        val sheet = atlas.sheet(categoryName(report.category), back = back, translucent = false)
        sheet.content(atlas.column().apply {
            setPadding(0, atlas.dp(4), 0, atlas.dp(4))
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ImageView(activity).apply {
                    background = atlas.surface(TINT, 12)
                    setImageResource(R.drawable.ic_atlas_reports)
                    setColorFilter(ACCENT)
                    scaleType = ImageView.ScaleType.CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(atlas.dp(40), atlas.dp(40)).apply { marginEnd = atlas.dp(12) })
                addView(atlas.text(display(report.status), 24f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            })
            if (report.note.isNotBlank()) {
                addView(atlas.text(report.note, 17f), LinearLayout.LayoutParams(-1, -2).apply { topMargin = atlas.dp(12) })
            }
            addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = atlas.dp(12) })
        })
        val metadata = atlas.column().apply {
            addView(atlas.detailRow("Observed", detail = time.format(Date(report.observedAt))))
            addView(atlas.detailRow("Saved here", detail = time.format(Date(report.admittedAt))))
            addView(atlas.detailRow("Expires", detail = time.format(Date(report.effectiveExpiresAt))))
            if (report.expiresAt != report.effectiveExpiresAt) {
                addView(atlas.detailRow("Signed expiry", detail = time.format(Date(report.expiresAt))))
            }
            addView(atlas.text(location, 15f, atlas.muted))
            addView(atlas.text("Signature checked. The trail conditions come from the reporter.", 13f, atlas.muted))
        }
        sheet.disclosure("Report details", metadata)
        if (report.isLocal && report.isCurrentAt(System.currentTimeMillis()) && !DiagnosticReportFixture.matches(report)) {
            sheet.disclosure("Publish online", onlineReports(activity, atlas, scope, report.bundleID) {})
        }
        if (showOnMap || fromMap) {
            val label = if (fromMap) "Return to map" else "Show on map"
            sheet.footer(atlas.button(label, primary = true) {
                sheet.dialog.dismiss()
                if (!fromMap) centerOn(MapPoint(report.latE7, report.lonE7))
            }.apply {
                setLeadingIcon(R.drawable.ic_report_pin, textColors)
            })
        }
        var expiry: Job? = null
        fun refresh() {
            expiry?.cancel()
            val now = System.currentTimeMillis()
            updateStatus(now)
            expiry = if (report.isCurrentAt(now)) scope.launch {
                delay((report.effectiveExpiresAt - now).coerceAtLeast(1L))
                updateStatus()
            } else null
        }
        sheet.show(registerRefresh(sheet.dialog, ::refresh) {
            expiry?.cancel()
            onClosed()
        })
        refresh()
    }

    fun newReport() {
        if (!saving) compose(ReportForm())
    }

    internal fun text(value: String) = TextView(activity).apply {
        text = value
        textSize = 16f
        setTextColor(INK)
        setPadding(atlas.dp(4), atlas.dp(8), atlas.dp(4), atlas.dp(8))
    }

    private fun action(value: String, click: () -> Unit) = Button(activity).apply {
        text = value
        isAllCaps = false
        minimumHeight = atlas.dp(48)
        stateListAnimator = null
        setPadding(atlas.dp(10), atlas.dp(6), atlas.dp(10), atlas.dp(6))
        background = controlBackground(Color.TRANSPARENT, 8)
        setTextColor(INK)
        setOnClickListener { click() }
    }

    private fun Button.setLeadingIcon(icon: Int, tint: ColorStateList) {
        val drawable = activity.getDrawable(icon)?.mutate() ?: return
        drawable.setTintList(tint)
        drawable.setBounds(0, 0, atlas.dp(20), atlas.dp(20))
        setCompoundDrawablesRelative(drawable, null, null, null)
        compoundDrawablePadding = atlas.dp(10)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPadding(atlas.dp(16), atlas.dp(8), atlas.dp(16), atlas.dp(8))
    }

    private fun reportFilter(label: String) = action(label) {}.apply {
        minimumWidth = atlas.dp(96)
        minWidth = atlas.dp(96)
        textSize = 14f
    }

    private fun filterAppearance(button: Button, selected: Boolean) {
        button.isSelected = selected
        button.setTextColor(if (selected) ACCENT else atlas.muted)
        button.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        val thumb = if (selected) atlas.paper else Color.TRANSPARENT
        button.background = InsetDrawable(controlBackground(thumb, 24), 0, atlas.dp(4), 0, atlas.dp(4))
        button.setPadding(atlas.dp(12), atlas.dp(2), atlas.dp(12), atlas.dp(2))
    }

    internal fun controlBackground(color: Int, radius: Int, outlined: Boolean = false) = RippleDrawable(
        ColorStateList.valueOf(0x23718383),
        atlas.surface(color, radius).apply {
            if (outlined) setStroke(atlas.dp(1), LINE)
        },
        atlas.surface(Color.WHITE, radius),
    )

    fun reportTitle(report: StoredReport): String = "${categoryName(report.category)}: ${display(report.status)}"

    private fun categoryName(category: String) = TYPES.firstOrNull { it.key == category }?.label ?: display(category)

    internal fun display(value: String) = value.replaceFirstChar { it.uppercase() }

    private fun age(time: Long): String {
        val minutes = ((System.currentTimeMillis() - time) / 60_000L).coerceAtLeast(0L)
        return when {
            minutes == 0L -> "Just now"
            minutes < 60 -> "${minutes}m ago"
            minutes < 1440 -> "${minutes / 60}h ago"
            else -> DateFormat.getDateInstance().format(Date(time))
        }
    }

    internal fun readError(error: Exception): String =
        if ((error as? ReportStoreException)?.reason == StoreFailure.CLOCK)
            "Check the device clock before continuing."
        else "Could not open or save reports. Try again."

    internal data class ReportType(val key: String, val label: String, val statuses: List<String>)
    companion object {
        val TYPES = listOf(
            ReportType("trail", "Trail condition", listOf("muddy", "icy", "damaged", "blocked", "good", "unknown")),
            ReportType("obstruction", "Obstruction", listOf("partial", "blocked", "clear", "unknown")),
            ReportType("water", "Water source", listOf("flowing", "low", "dry", "unknown")),
            ReportType("weather", "Weather", listOf("rain", "snow", "storm", "fog", "clear", "unknown")),
            ReportType("campsite", "Campsite", listOf("available", "occupied", "closed", "unknown")),
            ReportType("hut", "Hut", listOf("open", "closed", "unknown")),
            ReportType("crowding", "Crowding", listOf("quiet", "moderate", "busy", "unknown")),
            ReportType("note", "Other", listOf("observed", "unknown")),
        )
    }
}

internal fun isDiagnosticReportNote(note: String) = note.startsWith(ReportSessionCoordinator.TEST_NOTE_PREFIX)

// One bounded verified transaction at a time. Filtering can leave a page empty
// while its raw cursor still reaches older, relevant reports.
internal suspend fun collectCurrentMapReports(
    clock: () -> Long = System::currentTimeMillis,
    covered: (MapPoint) -> Boolean = { true },
    load: suspend (ReportPageCursor?) -> ReportPage,
): List<StoredReport> {
    val reports = mutableListOf<StoredReport>()
    var cursor: ReportPageCursor? = null
    do {
        val page = load(cursor)
        val now = clock()
        reports += page.reports.asSequence()
            .filter { it.isCurrentAt(now) && !DiagnosticReportFixture.matches(it) }
            .filter { covered(MapPoint(it.latE7, it.lonE7)) }
            .take(96 - reports.size)
            .toList()
        cursor = page.nextCursor.takeIf { page.hasMore }
        if (cursor != null && reports.size < 96) {
            // Let queued exchange work run before verifying another page.
            delay(16)
        }
    } while (cursor != null && reports.size < 96)
    return reports
}
