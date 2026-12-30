package org.trailmesh.app.maps

import org.trailmesh.app.AtlasPalette
import org.trailmesh.app.AtlasUi
import org.trailmesh.app.R
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputFilter
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.trailmesh.app.persistence.DiagnosticReportFixture
import org.trailmesh.app.persistence.ReportBounds
import org.trailmesh.app.persistence.ReportDraft
import org.trailmesh.app.persistence.ReportPage
import org.trailmesh.app.persistence.ReportPageCursor
import org.trailmesh.app.persistence.ReportRepository
import org.trailmesh.app.persistence.ReportStoreException
import org.trailmesh.app.persistence.StoreFailure
import org.trailmesh.app.persistence.StoreOutcome
import org.trailmesh.app.persistence.StoredReport
import org.trailmesh.app.session.ProductReportAccess
import org.trailmesh.app.session.ReportSessionCoordinator
import java.text.DateFormat
import java.util.Date

internal data class ReportPoint(val point: MapPoint, val accuracyM: Long)

internal class FieldReports(
    private val activity: Activity,
    private val atlas: AtlasUi,
    private val scope: CoroutineScope,
    private val chooseMapPoint: ((ReportPoint) -> Unit, () -> Unit) -> Unit,
    private val currentLocation: ((ReportPoint?) -> Unit) -> Unit,
    private val centerOn: (MapPoint) -> Unit,
    private val saved: () -> Unit,
    private val covered: (MapPoint) -> Boolean,
) {
    private val palette = AtlasPalette(activity)
    private val INK get() = palette.ink
    private val ACCENT get() = if (palette.dark) palette.ink else palette.action
    private val TINT get() = palette.tinted
    private val LINE get() = palette.line
    private val application = activity.applicationContext
    private var saving = false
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

    private suspend fun <T> withRepository(block: suspend (ReportRepository) -> T): T =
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
        val panel = column()
        val filters = LinearLayout(activity).apply {
            background = InsetDrawable(atlas.surface(TINT, 28), 0, 0, 0, 0)
            setPadding(dp(4), 0, dp(4), 0)
        }
        val rows = column()
        var history = false
        var next: ReportPageCursor? = null
        var currentPage: ReportPageCursor? = null
        var loading: Job? = null
        var displayGeneration = 0
        var storageBusy = false
        var clockRecoveryNeeded = false
        val sheet = atlas.sheet("Trail reports")
        val dialog = sheet.dialog
        val storage = column().apply { visibility = View.GONE }
        val storageMessage = text("").apply { visibility = View.GONE }
        val recoverClock = atlas.button("Recover after a clock change", primary = true) {}
        val removeExpired = atlas.secondaryButton("Remove expired reports", destructive = true) {}.apply {
            setLeadingIcon(R.drawable.ic_report_trash, textColors)
            background = controlBackground(Color.TRANSPARENT, 8)
            setPaddingRelative(dp(8), dp(8), dp(8), dp(8))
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
                                setPadding(0, dp(12), 0, dp(6))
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
                                View(activity).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(-1, dp(1)),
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
        storage.addView(recoverClock, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        storage.addView(removeExpired, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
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
        val rows = column().apply { addView(text("Loading reports…")) }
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
        val status = atlas.text("", 15f, atlas.muted).apply { setLineSpacing(dp(2).toFloat(), 1f) }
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
        sheet.content(column().apply {
            setPadding(0, dp(4), 0, dp(4))
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ImageView(activity).apply {
                    background = atlas.surface(TINT, 12)
                    setImageResource(R.drawable.ic_atlas_reports)
                    setColorFilter(ACCENT)
                    scaleType = ImageView.ScaleType.CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) })
                addView(atlas.text(display(report.status), 24f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            })
            if (report.note.isNotBlank()) {
                addView(atlas.text(report.note, 17f), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            }
            addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        })
        val metadata = column().apply {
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

    private fun compose(form: ReportForm) {
        val sheet = atlas.sheet("Leave a report", 0.74f)
        val dialog = sheet.dialog
        val categories = Spinner(activity).apply { contentDescription = "Report type" }
        val conditions = Spinner(activity).apply { contentDescription = "Status" }
        fun choices(labels: List<String>) =
            ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, labels)

        fun showConditions(category: Int, status: Int) {
            conditions.adapter = choices(TYPES[category].statuses.map(::display))
            conditions.setSelection(status)
        }
        categories.adapter = choices(TYPES.map { it.label })
        categories.setSelection(form.category)
        showConditions(form.category, form.status)
        categories.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit

            override fun onItemSelected(parent: AdapterView<*>?, view: View?, index: Int, id: Long) {
                if (form.category == index) return
                form.category = index
                showConditions(index, 0)
            }
        }

        val notes = EditText(activity).apply {
            hint = "Describe what you saw"
            filters = arrayOf(InputFilter.LengthFilter(480))
            minLines = 2
            maxLines = 5
            setText(form.note)
            setTextColor(INK)
            setHintTextColor(atlas.muted)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = atlas.surface(TINT, 12)
        }
        val status = atlas.text("", 15f, atlas.muted).apply {
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val mapChoice = atlas.text("Drop a pin where you saw it", 14f, atlas.muted)
        val gpsChoice = atlas.text("Use this phone’s position", 14f, atlas.muted).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val publicConsent = android.widget.Switch(activity).apply {
            text = "I understand this is a public report"
            setTextColor(INK)
            isChecked = form.publicConsent
            minHeight = dp(48)
        }
        val submit = atlas.button("Save report", primary = true) {}
        var waitingForLocation = false

        fun showStatus(message: String? = null) {
            status.text = message.orEmpty()
            status.visibility = if (message == null) View.GONE else View.VISIBLE
        }

        fun updateControls() {
            mapChoice.text = if (form.location != null && !form.usesGps) "Map point selected" else "Drop a pin where you saw it"
            gpsChoice.text = when {
                waitingForLocation -> "Finding your position…"
                form.location != null && form.usesGps -> "Current location selected"
                else -> "Use this phone’s position"
            }
            submit.isEnabled = !saving && !waitingForLocation && form.location != null && publicConsent.isChecked
            submit.text = if (saving) "Saving…" else "Save report"
        }

        fun saveInputs() {
            form.status = conditions.selectedItemPosition.coerceAtLeast(0)
            form.note = notes.text.toString()
            form.publicConsent = publicConsent.isChecked
        }

        sheet.section("Report type")
        sheet.content(pickerField(categories))
        sheet.section("Condition")
        sheet.content(pickerField(conditions))
        sheet.section("Report location")
        sheet.content(column().apply {
            background = atlas.surface(TINT, 16)
            addView(locationOption("Choose a point on the map", mapChoice, R.drawable.ic_report_pin) {
                if (saving) return@locationOption
                saveInputs()
                dialog.dismiss()
                chooseMapPoint(
                    { point ->
                        form.location = point
                        form.usesGps = false
                        compose(form)
                    },
                    { compose(form) },
                )
            })
            addView(View(activity).apply { setBackgroundColor(LINE) },
                LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart = dp(48); marginEnd = dp(12) })
            addView(locationOption("Use current location", gpsChoice, R.drawable.ic_atlas_locate) {
                if (waitingForLocation || saving) return@locationOption
                waitingForLocation = true
                showStatus()
                updateControls()
                currentLocation locationResult@{ point ->
                    waitingForLocation = false
                    if (!dialog.isShowing) return@locationResult
                    if (point == null) {
                        showStatus("Couldn’t get a location in this map. Try again or choose a point on the map.")
                    } else {
                        form.location = point
                        form.usesGps = true
                        showStatus()
                    }
                    updateControls()
                }
            })
        })
        sheet.content(status)
        sheet.section("Note")
        sheet.content(notes)
        sheet.content(publicConsent)
        sheet.note("Other hikers may receive this report and its location. It expires after 24 hours.")
        publicConsent.setOnCheckedChangeListener { _, _ -> updateControls() }
        sheet.footer(submit)
        updateControls()
        sheet.show()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        submit.setOnClickListener {
            if (saving || waitingForLocation || !publicConsent.isChecked) return@setOnClickListener
            val location = form.location ?: return@setOnClickListener
            saveInputs()
            val type = TYPES[form.category]
            val condition = type.statuses[form.status]
            val note = form.note.trim()
            if (isDiagnosticReportNote(note)) {
                showStatus("This note starts with a reserved test label. Change the note and try again.")
                return@setOnClickListener
            }
            val now = System.currentTimeMillis()
            val draft = ReportDraft(type.key, condition, now, location.point.latE7, location.point.lonE7,
                location.accuracyM, note, now + 86_400_000L)
            saving = true
            updateControls()
            sheet.setDismissEnabled(false)
            scope.launch {
                try {
                    val signer = ProductReportAccess.signer(application)
                    val outcome = withRepository { it.author(draft, signer, System::currentTimeMillis) }
                    if (outcome is StoreOutcome.Stored) {
                        dialog.dismiss()
                        android.widget.Toast.makeText(activity, "Report saved", android.widget.Toast.LENGTH_SHORT).show()
                        saved()
                    } else showStatus("Report could not be saved. Check the note and try again.")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    showStatus(readError(error))
                } finally {
                    saving = false
                    if (dialog.isShowing) {
                        sheet.setDismissEnabled(true)
                        updateControls()
                    }
                }
            }
        }
    }

    private class ReportForm {
        var category = 0
        var status = 0
        var note = ""
        var publicConsent = false
        var location: ReportPoint? = null
        var usesGps = false
    }

    private fun text(value: String) = TextView(activity).apply {
        text = value
        textSize = 16f
        setTextColor(INK)
        setPadding(dp(4), dp(8), dp(4), dp(8))
    }

    private fun action(value: String, click: () -> Unit) = Button(activity).apply {
        text = value
        isAllCaps = false
        minimumHeight = dp(48)
        stateListAnimator = null
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = controlBackground(Color.TRANSPARENT, 8)
        setTextColor(INK)
        setOnClickListener { click() }
    }

    private fun pickerField(spinner: Spinner) = FrameLayout(activity).apply {
        background = atlas.surface(TINT, 14)
        spinner.background = controlBackground(Color.TRANSPARENT, 12)
        spinner.minimumHeight = dp(48)
        spinner.setPaddingRelative(dp(12), dp(4), dp(40), dp(4))
        addView(spinner, FrameLayout.LayoutParams(-1, -2))
        addView(ImageView(activity).apply {
            setImageResource(R.drawable.ic_report_forward)
            setColorFilter(atlas.muted)
            rotation = 90f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(12)
        })
    }

    private fun locationOption(title: String, subtitle: TextView, icon: Int, click: () -> Unit) =
        LinearLayout(activity).apply {
            minimumHeight = dp(56)
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            background = controlBackground(Color.TRANSPARENT, 14)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(ImageView(activity).apply {
                setImageResource(icon)
                setColorFilter(ACCENT)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(12) })
            addView(column().apply {
                addView(atlas.text(title, 16f, bold = true))
                addView(subtitle)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageView(activity).apply {
                setImageResource(R.drawable.ic_report_forward)
                setColorFilter(atlas.muted)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(8) })
            setOnClickListener { click() }
        }

    private fun Button.setLeadingIcon(icon: Int, tint: ColorStateList) {
        val drawable = activity.getDrawable(icon)?.mutate() ?: return
        drawable.setTintList(tint)
        drawable.setBounds(0, 0, dp(20), dp(20))
        setCompoundDrawablesRelative(drawable, null, null, null)
        compoundDrawablePadding = dp(10)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(8), dp(16), dp(8))
    }

    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    private fun reportFilter(label: String) = action(label) {}.apply {
        minimumWidth = dp(96)
        minWidth = dp(96)
        textSize = 14f
    }

    private fun filterAppearance(button: Button, selected: Boolean) {
        button.isSelected = selected
        button.setTextColor(if (selected) ACCENT else atlas.muted)
        button.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        val thumb = if (selected) atlas.paper else Color.TRANSPARENT
        button.background = InsetDrawable(controlBackground(thumb, 24), 0, dp(4), 0, dp(4))
        button.setPadding(dp(12), dp(2), dp(12), dp(2))
    }

    private fun controlBackground(color: Int, radius: Int, outlined: Boolean = false) = RippleDrawable(
        ColorStateList.valueOf(0x23718383),
        atlas.surface(color, radius).apply {
            if (outlined) setStroke(dp(1), LINE)
        },
        atlas.surface(Color.WHITE, radius),
    )

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density + 0.5f).toInt()

    fun reportTitle(report: StoredReport): String = "${categoryName(report.category)}: ${display(report.status)}"

    private fun categoryName(category: String) = TYPES.firstOrNull { it.key == category }?.label ?: display(category)

    private fun display(value: String) = value.replaceFirstChar { it.uppercase() }

    private fun age(time: Long): String {
        val minutes = ((System.currentTimeMillis() - time) / 60_000L).coerceAtLeast(0L)
        return when {
            minutes == 0L -> "Just now"
            minutes < 60 -> "${minutes}m ago"
            minutes < 1440 -> "${minutes / 60}h ago"
            else -> DateFormat.getDateInstance().format(Date(time))
        }
    }

    private fun readError(error: Exception): String =
        if ((error as? ReportStoreException)?.reason == StoreFailure.CLOCK)
            "Check the device clock before continuing."
        else "Could not open or save reports. Try again."

    private data class ReportType(val key: String, val label: String, val statuses: List<String>)
    private companion object {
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

private fun isDiagnosticReportNote(note: String) = note.startsWith(ReportSessionCoordinator.TEST_NOTE_PREFIX)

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
