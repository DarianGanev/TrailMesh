package org.trailmesh.app.maps

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.trailmesh.app.AtlasUi
import org.trailmesh.app.R
import org.trailmesh.app.persistence.StoredReport
import kotlin.math.roundToInt

internal class CairnRoutePanel(
    activity: Activity,
    private val atlas: AtlasUi,
    private val route: HikingRoute,
    private val session: FieldRouteSession,
    private val openReports: () -> Unit,
    title: String,
    canSave: Boolean,
    saved: Boolean,
    nameRoute: () -> Unit,
    close: () -> Unit,
    fullscreen: () -> Unit,
    actions: View,
) : LinearLayout(activity) {
    val hiking = session.following
    private val body = column()
    private val estimate = atlas.text("—", 22f, atlas.ink, true)
    private val reportRow = column()
    private val remaining = atlas.text("—", 24f, atlas.ink, true)
    private val altitude = atlas.text("—", 24f, atlas.ink, true)
    private val readout = atlas.text("Slide along the trail", 13f, atlas.muted)
    private val graph = Profile()
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    private fun column() = LinearLayout(context).apply { orientation = VERTICAL }
    private fun space(top: Int = 0) = LayoutParams(-1, -2).apply { topMargin = dp(top) }

    init {
        orientation = VERTICAL
        background = atlas.surface(atlas.paper, 30)
        elevation = dp(6).toFloat()
        setPadding(dp(20), dp(if (hiking) 20 else 16), dp(20), dp(if (hiking) 16 else 20))
        addView(ScrollView(context).apply { addView(body, -1, -2) }, LayoutParams(-1, -2, 1f))
        val heading = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        fun control(label: String, icon: Int, click: () -> Unit) {
            heading.addView(android.widget.ImageButton(context).apply {
                contentDescription = label
                background = atlas.surface(atlas.palette.tinted, 22)
                setImageResource(icon)
                setColorFilter(if (saved && icon == R.drawable.cairn_bookmark) atlas.action else atlas.ink)
                setPadding(dp(11), dp(11), dp(11), dp(11))
                setOnClickListener { click() }
            }, dp(44), dp(44))
        }
        if (!hiking) control("Clear route", R.drawable.ic_atlas_back, close)
        heading.addView(atlas.text(if (hiking) "Active hike" else title, 23f, atlas.ink, true).apply {
            letterSpacing = -0.025f
            if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }, LayoutParams(0, -2, 1f).apply {
            if (!hiking) marginStart = dp(10)
            marginEnd = dp(10)
        })
        if (hiking) control("Hide active hike panel", R.drawable.ic_map_close, close)
        else if (canSave) control(if (saved) "Rename route" else "Save route", R.drawable.cairn_bookmark, nameRoute)
        body.addView(heading)
        if (!hiking) {
            val places = listOf(session.origin?.displayName ?: "Current location") +
                session.stops.map { it.displayName } + session.destination?.displayName.orEmpty()
            if (session.gapMeters > 0) {
                body.addView(atlas.text("Mapped section · stops " + session.gapMeters + " m before the pin", 14f, atlas.ink, true))
            }
            body.addView(atlas.text(places.joinToString(" → "), 14f, atlas.muted), space(8))
        }
        body.addView(metrics(), space(if (hiking) 14 else 16))
        if (!hiking) {
            val labels = listOf("Ungraded", "Easy paths", "Mountain paths", "Demanding mountain paths",
                "Alpine trails", "Demanding alpine trails", "Difficult alpine trails")
            val grade = session.maximumGrade
            body.addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(atlas.text("Grade $grade · " + labels[grade], 14f, atlas.ink, true), LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })
                addView(atlas.button("Fullscreen", action = fullscreen).apply {
                    setTextColor(if (atlas.dark) atlas.ink else atlas.action)
                    setTextSize(14f)
                    setPadding(0, 0, 0, 0)
                    val icon = activity.getDrawable(R.drawable.cairn_fit)?.mutate()
                    icon?.setTint(currentTextColor)
                    icon?.setBounds(0, 0, dp(18), dp(18))
                    setCompoundDrawablesRelative(icon, null, null, null)
                    compoundDrawablePadding = dp(6)
                }, -2, dp(44))
            }, space(6))
        }
        if (!hiking && route.elevation.size > 1) {
            body.addView(android.widget.FrameLayout(context).apply {
                addView(graph, -1, -2)
                addView(readout.apply { text = "" })
            })
            val listed = session.destination?.let { place ->
                resources.openRawResource(R.raw.place_elevations).bufferedReader().use {
                    org.json.JSONObject(it.readText()).optInt(place.id).takeIf { height -> height > 0 }
                }
            }
            val high = "Terrain high %,d m".format(route.elevation.max().roundToInt())
            val description = listed?.let { "Listed %,d m · ".format(it) }.orEmpty() + high
            body.addView(actionRow("Elevation details", R.drawable.cairn_mountain, description) {
                val sheet = atlas.sheet("Elevation")
                sheet.note(title)
                if (listed != null) sheet.content(atlas.detailRow(
                    "Listed elevation", "%,d m".format(listed), R.drawable.cairn_mountain
                ))
                sheet.content(atlas.text(
                    "$high. The profile samples the route and may miss the exact summit.", 14f
                ).apply {
                    background = atlas.surface(atlas.palette.tinted, 14)
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                })
                val loss = route.elevation.zipWithNext().sumOf { (a, b) -> (a - b).coerceAtLeast(0.0) }
                val net = (route.elevation.last() - route.elevation.first()).roundToInt()
                sheet.content(LinearLayout(context).apply {
                    setPadding(0, dp(18), 0, dp(8))
                    fun value(label: String, metres: Int) {
                        addView(column().apply {
                            addView(metricValue("%,d m".format(metres)))
                            addView(atlas.text(label, 14f, atlas.muted))
                        }, LayoutParams(0, -2, 1f))
                    }
                    value("Total descent", loss.roundToInt())
                    value(if (net <= 0) "Net drop" else "Net rise", kotlin.math.abs(net))
                })
                sheet.note("Every downhill section counts toward descent. Net change compares the start and finish.")
                sheet.show()
            })
        } else if (!hiking) {
            body.addView(atlas.text("Elevation profile unavailable", 14f, atlas.muted))
        }
        divider(10)
        body.addView(reportRow)
        reports(emptyList())
        addView(actions, space(if (hiking) 10 else 4))
    }

    private fun divider(top: Int) {
        body.addView(View(context).apply { setBackgroundColor(atlas.line) }, space(top).apply { height = dp(1) })
    }

    private fun actionRow(title: String, icon: Int, subtitle: String? = null, detail: String? = null, click: () -> Unit) =
        atlas.detailRow(title, subtitle, icon, detail, click).apply {
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_atlas_back)
                rotation = 180f
                setColorFilter(atlas.muted)
            }, LayoutParams(dp(18), dp(18)).apply { marginStart = dp(6) })
        }

    fun reports(items: List<StoredReport>) {
        val latest = items.maxByOrNull { it.observedAt }
        reportRow.removeAllViews()
        if (latest == null) {
            reportRow.addView(actionRow("Reports along the route", R.drawable.cairn_message, click = openReports))
            return
        }
        val age = android.text.format.DateUtils.getRelativeTimeSpanString(latest.observedAt, System.currentTimeMillis(), 60000L)
        val count = items.size.toString() + if (items.size == 1) " report" else " reports"
        val title = latest.status.replaceFirstChar { it.uppercase() }
        val category = latest.category.replaceFirstChar { it.uppercase() }
        reportRow.addView(actionRow(
            if (hiking) count else title,
            if (latest.category == "obstruction") R.drawable.cairn_alert else R.drawable.cairn_message,
            (if (hiking) title else category) + " · $age",
            if (hiking) null else count, openReports,
        ))
    }

    private fun metricValue(value: String) = atlas.text("", 24f, atlas.ink, true).apply {
        text = SpannableString(value).apply {
            for (unit in Regex("[a-z]+").findAll(value)) {
                setSpan(RelativeSizeSpan(0.75f), unit.range.first, unit.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    private fun metrics() = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        fun metric(label: String, value: TextView) {
            if (childCount > 0) {
                addView(View(context).apply { setBackgroundColor(atlas.line) },
                    LayoutParams(dp(1), dp(50)).apply { setMargins(dp(10), 0, dp(10), 0) })
            }
            addView(column().apply {
                value.setSingleLine()
                value.setAutoSizeTextTypeUniformWithConfiguration(14, 24, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                value.minimumHeight = dp(30)
                addView(value, -1, -2)
                addView(atlas.text(label, 13f, atlas.muted), space(3))
            }, LayoutParams(0, -2, 1f).apply {
                if (value === altitude) marginStart = dp(12)
            })
        }
        if (hiking) {
            metric("Remaining", remaining)
            metric("Est. time", estimate)
            metric("Elevation", altitude)
        } else {
            val minutes = (route.seconds / 60).roundToInt().coerceAtLeast(1)
            val duration = if (minutes < 60) "$minutes min" else "%dh %02dm".format(minutes / 60, minutes % 60)
            val up = route.elevation.zipWithNext().sumOf { (a, b) -> (b - a).coerceAtLeast(0.0) }
            val down = route.elevation.zipWithNext().sumOf { (a, b) -> (a - b).coerceAtLeast(0.0) }
            val change = if (route.elevation.size < 2) "—" else "%,d m".format(maxOf(up, down).roundToInt())
            metric("Distance", metricValue("%.1f km".format(route.distanceKm)))
            metric("Est. time", metricValue(duration))
            metric(if (down > up) "Total descent" else "Total ascent", metricValue(change))
        }
    }

    fun progress(km: Double?, metres: Int?, seconds: Double?) {
        estimate.text = seconds?.takeIf { route.distanceKm > 0 }?.let {
            val minutes = (it / 60).roundToInt().coerceAtLeast(1)
            if (minutes < 60) "$minutes min" else "%dh %02dm".format(minutes / 60, minutes % 60)
        } ?: "—"
        remaining.text = km?.let { "%.1f km".format(it) } ?: "—"
        altitude.text = metres?.let { "%,d m".format(it) } ?: "—"
        graph.position = km?.takeIf { route.distanceKm > 0 }?.let {
            (1 - it / route.distanceKm).toFloat().coerceIn(0f, 1f)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val max = (resources.displayMetrics.heightPixels * if (hiking) 0.53 else 0.60).roundToInt()
        val limit = minOf(max, MeasureSpec.getSize(heightMeasureSpec))
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
    }

    private inner class Profile : View(this@CairnRoutePanel.context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val values = route.elevation
        private val low = values.minOrNull() ?: 0.0
        private val high = values.maxOrNull() ?: low
        private val span = (high - low).coerceAtLeast(1.0)
        private val widthPx get() = width.coerceAtLeast(1).toFloat()
        var position: Float? = null
            set(value) { field = value; invalidate() }

        init {
            minimumHeight = dp(if (hiking) 40 else 74)
            contentDescription = "Elevation profile, %,d to %,d metres".format(low.roundToInt(), high.roundToInt())
            isClickable = !hiking
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (hiking || values.size < 2) return false
            if (event.actionMasked == MotionEvent.ACTION_CANCEL) return true
            val fraction = (event.x / widthPx).coerceIn(0f, 1f)
            position = fraction
            val sample = values[(fraction * values.lastIndex).roundToInt()]
            readout.text = "%.1f km · %,d m".format(fraction * route.distanceKm, sample.roundToInt())
            if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
            return true
        }

        override fun onDraw(canvas: Canvas) {
            val w = widthPx
            val base = (height - dp(if (hiking) 9 else 3)).toFloat()
            fun y(v: Double) = base - (base - dp(6)) * ((v - low) / span).toFloat()
            val path = Path()
            values.forEachIndexed { index, value ->
                val x = w * index / values.lastIndex
                if (index == 0) path.moveTo(x, y(value)) else path.lineTo(x, y(value))
            }
            paint.color = atlas.action
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2).toFloat()
            canvas.drawPath(path, paint)
            path.lineTo(w, base)
            path.lineTo(0f, base)
            path.close()
            paint.style = Paint.Style.FILL
            val rgb = atlas.action and 0x00ffffff
            paint.shader = LinearGradient(0f, 0f, 0f, base, rgb or 0x52000000, rgb or 0x0d000000, Shader.TileMode.CLAMP)
            canvas.drawPath(path, paint)
            paint.shader = null
            if (hiking) {
                paint.color = atlas.palette.tinted
                paint.strokeWidth = dp(6).toFloat()
                canvas.drawLine(0f, base, w, base, paint)
            }
            position?.let {
                val x = if (hiking) dp(8) + it * (w - dp(16)) else it * w
                val py = if (hiking) base else y(values[(it * values.lastIndex).roundToInt()])
                paint.color = atlas.action
                paint.strokeWidth = dp(if (hiking) 4 else 1).toFloat()
                canvas.drawLine(if (hiking) 0f else x, if (hiking) base else 0f, x, base, paint)
                canvas.drawCircle(x, py, dp(7).toFloat(), paint)
                paint.style = Paint.Style.STROKE
                paint.color = atlas.paper
                paint.strokeWidth = dp(2).toFloat()
                canvas.drawCircle(x, py, dp(7).toFloat(), paint)
            }
        }
    }
}
