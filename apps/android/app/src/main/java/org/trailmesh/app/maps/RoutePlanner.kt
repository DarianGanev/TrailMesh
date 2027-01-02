package org.trailmesh.app.maps

import org.trailmesh.app.drawPath
import android.view.View
import android.widget.LinearLayout
import kotlin.math.roundToInt
import org.trailmesh.app.R
import org.trailmesh.app.maps.FieldRoutes.Draft

internal fun FieldRoutes.showPlanner(draft: Draft, editing: Boolean, notice: String? = null) {
    markStops(draft.stops)
    val back: (() -> Unit)? = if (editing) ({ showPreview() }) else null
    val sheet = atlas.sheet(if (editing) "Edit route" else "Plan a hike", back = back)
    val scale = activity.resources.displayMetrics.density
    fun dp(value: Int) = (value * scale).roundToInt()
    val fields = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    fun endpoint(label: String, value: String, icon: Int, action: () -> Unit) {
        val row = atlas.detailRow(value, if (label == "Start") "Starting point" else label, icon, click = action)
        row.addView(chevron().apply { rotation = 180f })
        fields.addView(row, -1, -2)
    }
    endpoint("Start", draft.start?.displayName ?: "Current location", R.drawable.cairn_origin) {
        sheet.dialog.dismiss()
        selectPlace("Choose a start", { showPlanner(draft, editing) }, {
            draft.chooseStart(null)
            showPlanner(draft, editing)
        }) { place ->
            draft.chooseStart(place)
            showPlanner(draft, editing)
        }
    }
    fields.addView(View(activity).apply { setBackgroundColor(atlas.line) },
        LinearLayout.LayoutParams(-1, dp(1)))
    fun pickStop(index: Int) {
        selectPlace("Choose a stop", { showPlanner(draft, editing) }, null) { place ->
            if (index == draft.stops.size) draft.stops.add(place) else draft.stops[index] = place
            showPlanner(draft, editing)
        }
    }
    fun editStops() {
        val options = atlas.sheet("Route stops", back = { showPlanner(draft, editing) })
        fun done() {
            options.dialog.dismiss()
            showPlanner(draft, editing)
        }
        fun update() {
            options.dialog.dismiss()
            if (draft.stops.isEmpty()) showPlanner(draft, editing) else editStops()
        }
        markStops(draft.stops)
        draft.stops.forEachIndexed { index, place ->
            val row = LinearLayout(activity).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
            val badge = atlas.text((index + 1).toString(), 13f, android.graphics.Color.WHITE, true).apply {
                gravity = android.view.Gravity.CENTER
                background = atlas.surface(atlas.action, 12)
            }
            row.addView(badge, dp(24), dp(24))
            row.addView(atlas.button(place.displayName) {
                options.dialog.dismiss()
                pickStop(index)
            }.apply { gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL },
                LinearLayout.LayoutParams(0, -2, 1f))
            fun control(title: String, rotation: Float, change: () -> Unit) {
                row.addView(android.widget.ImageButton(activity).apply {
                    contentDescription = title
                    background = atlas.surface(atlas.palette.tinted, 22)
                    setImageResource(if (rotation == 0f) R.drawable.ic_map_close else R.drawable.ic_atlas_back)
                    setColorFilter(atlas.ink)
                    this.rotation = rotation
                    setOnClickListener { change(); update() }
                }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(4) })
            }
            if (index > 0) control("Move up", 90f) { java.util.Collections.swap(draft.stops, index, index - 1) }
            if (index < draft.stops.lastIndex) control("Move down", -90f) { java.util.Collections.swap(draft.stops, index, index + 1) }
            control("Remove stop", 0f) { draft.stops.removeAt(index) }
            options.content(row)
        }
        options.content(atlas.button("+  Add stop") {
            options.dialog.dismiss()
            pickStop(draft.stops.size)
        }.apply { setTextColor(atlas.action); gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL })
        options.footer(atlas.button("Done", primary = true, action = ::done))
        show(options)
    }
    if (draft.stops.isNotEmpty()) {
        val count = if (draft.stops.size == 1) "1 stop" else "${draft.stops.size} stops"
        val summary = draft.stops.take(2).joinToString(" · ") { it.displayName } +
            if (draft.stops.size > 2) " …" else ""
        val row = sheet.choiceControl(count, summary, R.drawable.ic_atlas_route,
            emphasizeLabel = true, endpoint = true) {
            sheet.dialog.dismiss()
            editStops()
        } as LinearLayout
        row.minimumHeight = dp(58)
        row.addView(chevron())
        fields.addView(row, -1, -2)
        fields.addView(View(activity).apply { setBackgroundColor(atlas.line) }, -1, dp(1))
    }
    endpoint("Destination", draft.destination?.displayName ?: "Choose a destination", R.drawable.ic_report_pin) {
        sheet.dialog.dismiss()
        selectPlace("Choose a destination", { showPlanner(draft, editing) }, null) { place ->
            draft.destination = place
            showPlanner(draft, editing)
        }
    }
    val start = draft.start ?: draft.resolvedStart?.let {
        MountainPlace("", "Previous start", emptyList(), "point", it)
    }
    val destination = draft.destination
    fields.addView(View(activity).apply { setBackgroundColor(atlas.line) }, -1, dp(1))
    sheet.content(fields, top = 0)
    val actions = LinearLayout(activity)
    fun action(title: String, icon: Int, click: () -> Unit) = atlas.button(title, action = click).apply {
        setPadding(0, 0, 0, 0)
        setTextSize(14f)
        setTextColor(if (atlas.dark) atlas.ink else atlas.action)
        if (icon != 0) {
            val symbol = activity.getDrawable(icon)?.mutate()
            symbol?.setBounds(0, 0, dp(18), dp(18))
            symbol?.setTint(currentTextColor)
            compoundDrawablePadding = dp(5)
            setCompoundDrawablesRelative(symbol, null, null, null)
        }
        actions.addView(this, LinearLayout.LayoutParams(-2, dp(44)))
    }
    val reverse = action("Reverse", R.drawable.cairn_reverse) {
        if (start != null && destination != null) {
            sheet.dialog.dismiss()
            draft.chooseStart(destination)
            draft.stops.reverse()
            draft.destination = start
            showPlanner(draft, editing)
        }
    }
    reverse.contentDescription = "Reverse direction"
    reverse.isEnabled = start != null && destination != null && (start.point != destination.point || draft.stops.isNotEmpty())
    if (!reverse.isEnabled) reverse.alpha = .5f
    actions.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
    if (destination != null) {
        action("Add stop", 0) {
            sheet.dialog.dismiss()
            pickStop(draft.stops.size)
        }
        actions.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
    }
    val map = activity as? org.trailmesh.app.MainActivity
    if (!editing && map != null && map.region.fieldRouteSession.route == null) {
        action("Draw a path", R.drawable.cairn_compose) {
            sheet.dialog.dismiss()
            map.drawPath()
        }
    }
    sheet.content(actions, top = 0)
    val gradeBar = LinearLayout(activity).apply {
        background = atlas.surface(atlas.palette.tinted, 30)
        setPadding(dp(3), dp(3), dp(3), dp(3))
    }
    val grades = listOf(-1) + (if (draft.grade == 0) 0..6 else 1..6)
    val gradeHint = atlas.text("", 14f, atlas.muted)
    val arrow = chevron()
    val gradeRow = LinearLayout(activity).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL
        minimumHeight = dp(58)
        addView(android.widget.ImageView(activity).apply {
            setImageResource(R.drawable.cairn_mountain)
            setColorFilter(if (atlas.dark) atlas.ink else atlas.action)
        }, dp(22), dp(22))
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(atlas.text("Trail grade", 16f, bold = true))
            addView(gradeHint)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        addView(arrow)
        setOnClickListener {
            gradeBar.visibility = if (gradeBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            arrow.rotation = if (gradeBar.visibility == View.VISIBLE) 90f else -90f
        }
    }
    fun selectGrade(grade: Int) {
        draft.grade = grade
        gradeBar.visibility = View.GONE
        arrow.rotation = -90f
        gradeHint.text = if (grade == -1) "Automatic · Lowest grade with a route" else "Grade $grade · " + listOf("Ungraded", "Easy paths", "Mountain paths", "Demanding mountain paths",
            "Alpine trails", "Demanding alpine trails", "Difficult alpine trails")[grade]
        for (index in 0 until gradeBar.childCount) {
            val button = gradeBar.getChildAt(index) as android.widget.Button
            val selected = grade == grades[index]
            button.isSelected = selected
            button.setTextColor(if (selected) android.graphics.Color.WHITE else atlas.ink)
            button.background = if (selected) atlas.surface(atlas.action, 24) else null
        }
    }
    for (grade in grades) {
        val button = atlas.button(if (grade == -1) "Auto" else grade.toString()) { selectGrade(grade) }
        button.setPadding(0, 0, 0, 0)
        button.contentDescription = if (grade == -1) "Automatic" else "Grade $grade"
        gradeBar.addView(button, LinearLayout.LayoutParams(0, (46 * scale).toInt(), 1f))
    }
    selectGrade(draft.grade)
    sheet.content(gradeRow, top = 0)
    sheet.content(gradeBar, top = 0)
    val places = listOfNotNull(draft.start) + draft.stops + listOfNotNull(destination)
    if (destination != null && places.size > 1) {
        framePlan(places.map { it.point })
    }
    val samePlace = places.zipWithNext().any { (a, b) -> a.point == b.point }
    if (samePlace) sheet.note("Choose different places for consecutive stops.")
    else notice?.let(sheet::note)
    sheet.footer(atlas.button(if (editing) "Show preview" else "Preview route", primary = true) {
        sheet.dialog.dismiss()
        compute(draft, editing)
    }.apply {
        isEnabled = destination != null && !samePlace
        val symbol = activity.getDrawable(R.drawable.ic_atlas_route)?.mutate()
        symbol?.setTint(currentTextColor)
        symbol?.setBounds(0, 0, dp(20), dp(20))
        compoundDrawablePadding = dp(8)
        setCompoundDrawablesRelative(symbol, null, null, null)
        addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val inset = ((right - left - paint.measureText(text.toString()) - dp(28)) / 2).toInt()
                .coerceAtLeast(dp(12))
            if (paddingLeft != inset) setPadding(inset, paddingTop, inset, paddingBottom)
        }
    })
    show(sheet)
}

private fun FieldRoutes.chevron() = android.widget.ImageView(activity).apply {
    setImageResource(R.drawable.ic_atlas_back)
    setColorFilter(atlas.action)
    rotation = -90f
}
