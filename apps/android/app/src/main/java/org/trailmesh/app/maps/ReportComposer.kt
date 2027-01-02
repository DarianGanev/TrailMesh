package org.trailmesh.app.maps

import org.trailmesh.app.internetMode
import android.graphics.Color
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.trailmesh.app.R
import org.trailmesh.app.maps.FieldReports.Companion.TYPES
import org.trailmesh.app.persistence.ReportDraft
import org.trailmesh.app.persistence.StoreOutcome
import org.trailmesh.app.session.ProductReportAccess

internal fun FieldReports.compose(form: ReportForm) {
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
        setPadding(atlas.dp(10), atlas.dp(10), atlas.dp(10), atlas.dp(10))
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
        minHeight = atlas.dp(48)
    }
    val gateway = reportGateway(activity)
    val publish = android.widget.Switch(activity).apply {
        text = "Publish online"
        setTextColor(atlas.ink)
        minHeight = atlas.dp(48)
        isEnabled = gateway != null && activity.internetMode != ReportNetwork.OFF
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
        submit.text = if (saving) "Saving…" else if (publish.isChecked) "Publish report" else "Save report"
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
    sheet.content(atlas.column().apply {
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
            LinearLayout.LayoutParams(-1, atlas.dp(1)).apply { marginStart = atlas.dp(48); marginEnd = atlas.dp(12) })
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
    sheet.content(publish)
    sheet.note(when {
        gateway == null -> "Online publishing is unavailable. Nearby works offline."
        !publish.isEnabled -> "Enable internet access to publish."
        else -> "Anyone can see the note, time, location and signing key."
    })
    publish.setOnCheckedChangeListener { _, _ -> updateControls() }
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
        val upload = publish.isChecked
        publish.isEnabled = false
        saving = true
        updateControls()
        sheet.setDismissEnabled(false)
        scope.launch {
            try {
                val signer = ProductReportAccess.signer(application)
                val outcome = withRepository { it.author(draft, signer, System::currentTimeMillis) }
                if (outcome is StoreOutcome.Stored) {
                    val message = if (upload && gateway != null) {
                        "Saved on this phone. " + transferReport(activity, gateway, outcome.id)
                    } else "Report saved"
                    dialog.dismiss()
                    android.widget.Toast.makeText(activity, message, android.widget.Toast.LENGTH_LONG).show()
                    saved()
                } else showStatus("Report could not be saved. Check the note and try again.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showStatus(readError(error))
            } finally {
                saving = false
                if (dialog.isShowing) {
                    publish.isEnabled = gateway != null && activity.internetMode != ReportNetwork.OFF
                    sheet.setDismissEnabled(true)
                    updateControls()
                }
            }
        }
    }
}

internal class ReportForm {
    var category = 0
    var status = 0
    var note = ""
    var publicConsent = false
    var location: ReportPoint? = null
    var usesGps = false
}

private fun FieldReports.pickerField(spinner: Spinner) = FrameLayout(activity).apply {
    background = atlas.surface(TINT, 14)
    spinner.background = controlBackground(Color.TRANSPARENT, 12)
    spinner.minimumHeight = atlas.dp(48)
    spinner.setPaddingRelative(atlas.dp(12), atlas.dp(4), atlas.dp(40), atlas.dp(4))
    addView(spinner, FrameLayout.LayoutParams(-1, -2))
    addView(ImageView(activity).apply {
        setImageResource(R.drawable.ic_report_forward)
        setColorFilter(atlas.muted)
        rotation = 90f
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }, FrameLayout.LayoutParams(atlas.dp(18), atlas.dp(18), Gravity.END or Gravity.CENTER_VERTICAL).apply {
        marginEnd = atlas.dp(12)
    })
}

private fun FieldReports.locationOption(title: String, subtitle: TextView, icon: Int, click: () -> Unit) =
    LinearLayout(activity).apply {
        minimumHeight = atlas.dp(56)
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        background = controlBackground(Color.TRANSPARENT, 14)
        setPadding(atlas.dp(12), atlas.dp(10), atlas.dp(12), atlas.dp(10))
        addView(ImageView(activity).apply {
            setImageResource(icon)
            setColorFilter(ACCENT)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(atlas.dp(22), atlas.dp(22)).apply { marginEnd = atlas.dp(12) })
        addView(atlas.column().apply {
            addView(atlas.text(title, 16f, bold = true))
            addView(subtitle)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(ImageView(activity).apply {
            setImageResource(R.drawable.ic_report_forward)
            setColorFilter(atlas.muted)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(atlas.dp(18), atlas.dp(18)).apply { marginStart = atlas.dp(8) })
        setOnClickListener { click() }
    }
