package org.trailmesh.app

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal val Context.atlasPreferences
    get() = getSharedPreferences("atlas", Context.MODE_PRIVATE)

internal enum class AtlasAppearance(val label: String) {
    SYSTEM("Follow system"), LIGHT("Light"), DARK("Dark"), CONTRAST("High contrast");

    fun dark(context: Context) = this == DARK || this == SYSTEM &&
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES

    companion object {
        fun read(context: Context) = entries.firstOrNull {
            it.name == context.atlasPreferences.getString("appearance", null)
        } ?: SYSTEM
    }
}

internal class AtlasPalette(context: Context) {
    val appearance = AtlasAppearance.read(context)
    val dark = appearance.dark(context)
    private val highContrast = appearance == AtlasAppearance.CONTRAST
    val paper = if (dark) 0xFF162527.toInt() else if (highContrast) Color.WHITE else 0xFFF4F7F6.toInt()
    val tinted = if (dark) 0xFF263A3A.toInt() else if (highContrast) Color.WHITE else 0xFFE7EEEC.toInt()
    val ink = if (dark) 0xFFF0F6F3.toInt() else if (highContrast) Color.BLACK else 0xFF102C35.toInt()
    val muted = if (dark) 0xFFB4C9C5.toInt() else if (highContrast) Color.BLACK else 0xFF455B60.toInt()
    val line = if (dark) 0xFF506663.toInt() else if (highContrast) Color.BLACK else 0xFFCBD8D5.toInt()
    val action = if (highContrast) Color.BLACK else 0xFF164B56.toInt()

}

internal class AtlasUi(
    private val activity: Activity,
    private val openMaps: () -> Unit,
    private val openNearby: () -> Unit,
    private val openCredits: () -> Unit,
    private val openDiagnostics: () -> Unit,
    private val clearExpiredReports: () -> Unit,
) {
    val palette = AtlasPalette(activity)
    private val appearance get() = palette.appearance
    val dark get() = palette.dark
    val paper get() = palette.paper
    val ink get() = palette.ink
    val muted get() = palette.muted
    val line get() = palette.line
    val action get() = palette.action
    private val dialogs = mutableSetOf<Dialog>()

    fun close() {
        dialogs.toList().forEach(Dialog::dismiss)
    }

    private fun show(dialog: Dialog, onDismiss: () -> Unit = {}) {
        dialogs += dialog
        dialog.setOnDismissListener {
            dialogs -= dialog
            onDismiss()
        }
        dialog.show()
    }

    fun showSettings() {
        val sheet = sheet("Settings")
        sheet.section("Appearance")
        sheet.row("Appearance mode", appearance.label) {
            show(AlertDialog.Builder(activity)
                .setTitle("Appearance")
                .setSingleChoiceItems(AtlasAppearance.entries.map { it.label }.toTypedArray(), appearance.ordinal) {
                    dialog, selected ->
                    dialog.dismiss()
                    val preference = AtlasAppearance.entries[selected]
                    if (preference != appearance) {
                        activity.atlasPreferences.edit().putString("appearance", preference.name).apply()
                        sheet.dialog.dismiss()
                        activity.recreate()
                    }
                }.setNegativeButton("Cancel", null).create())
        }
        sheet.section("On this phone")
        sheet.row("Offline maps and storage") { sheet.dialog.dismiss(); openMaps() }
        sheet.row("Location and Bluetooth") {
            sheet.dialog.dismiss()
            showPermissions()
        }
        sheet.section("Your data")
        sheet.row("Sharing and privacy") {
            sheet.dialog.dismiss()
            showSharing()
        }
        sheet.section("About TrailMesh")
        sheet.row("How TrailMesh works") { sheet.dialog.dismiss(); showWelcome() }
        sheet.row("Map data and licences") { sheet.dialog.dismiss(); openCredits() }
        @Suppress("DEPRECATION")
        val version = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
        if (!version.isNullOrBlank()) sheet.note("App version $version")
        if (activity.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            sheet.row("Developer tools") { sheet.dialog.dismiss(); openDiagnostics() }
        }
        sheet.show()
    }

    private fun showPermissions() {
        val sheet = sheet("Location and Bluetooth")
        sheet.note("TrailMesh uses location to center the map and place reports. Nearby uses Bluetooth and Wi-Fi to find and share with hikers in range.")
        sheet.row("App permissions") {
            activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", activity.packageName, null)))
        }
        sheet.row("Bluetooth settings") { activity.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        sheet.show()
    }

    private fun showSharing() {
        val sheet = sheet("Sharing and privacy")
        sheet.note("Trail reports are public. A report includes the location you choose and can reach other hikers through Nearby.")
        sheet.row("Manage Nearby") { sheet.dialog.dismiss(); openNearby() }
        sheet.row("Delete expired reports") {
            sheet.dialog.dismiss()
            show(AlertDialog.Builder(activity)
                .setTitle("Delete expired reports?")
                .setMessage("Check that your phone’s date and time are correct. This deletes expired reports from this phone. Downloaded maps and copies on other phones stay available.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clock is correct. Delete") { _, _ -> clearExpiredReports() }
                .create())
        }
        sheet.show()
    }

    fun showWelcome() {
        val steps = listOf(
            WelcomeStep("Take the trail offline",
                "Download a mountain map before you leave. Search for places, plan a hike and follow the route without a connection."),
            WelcomeStep("See what’s on the trail",
                "Trail reports are public. Tap a pin to read a report. To leave one, choose your location or another spot on the map."),
            WelcomeStep("Share with hikers nearby",
                "Choose a route or map area. Nearby exchanges public reports with hikers in range who also use TrailMesh."),
        )
        var stepIndex = 0
        var playOpening = true
        val dialog = Dialog(activity)
        val scroll = ScrollView(activity).apply { isFillViewport = true }
        val page = column().apply { setPadding(dp(26), dp(24), dp(26), dp(24)) }
        scroll.addView(page, MATCH_PARENT, WRAP_CONTENT)
        dialog.setContentView(scroll)
        fun finish(browse: Boolean) {
            activity.atlasPreferences.edit().putBoolean("welcome_complete", true).apply()
            dialog.dismiss()
            if (browse) openMaps()
        }
        fun render() {
            page.removeAllViews()
            page.background = surface(paper, 0)
            val controls = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
            val back = button("Back") { stepIndex--; render() }.apply {
                visibility = if (stepIndex == 0) View.INVISIBLE else View.VISIBLE
            }
            controls.addView(back)
            controls.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
            controls.addView(button("Explore first") { finish(false) })
            page.addView(controls)
            val step = steps[stepIndex]
            page.addView(WelcomeArt(activity, stepIndex, playOpening), item(top = 12, height = dp(200)))
            playOpening = false
            val progress = LinearLayout(activity).apply {
                contentDescription = "Page ${stepIndex + 1} of ${steps.size}"
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                steps.indices.forEach { index ->
                    addView(View(activity).apply {
                        background = surface(if (index == stepIndex) ink else line, 3)
                    }, LinearLayout.LayoutParams(dp(if (index == stepIndex) 22 else 8), dp(5)).apply {
                        marginEnd = dp(5)
                    })
                }
            }
            page.addView(progress, item(top = 24))
            page.addView(text(step.title, 34f, bold = true).apply { markHeading(this) }, item(top = 15))
            page.addView(text(step.body, 17f, muted), item(top = 10))
            val next = if (stepIndex == steps.lastIndex) "Choose a map" else "Continue"
            page.addView(button(next, primary = true) {
                if (stepIndex == steps.lastIndex) finish(true) else { stepIndex++; render() }
            }, item(top = 26))
            scroll.scrollTo(0, 0)
            page.announceForAccessibility(step.title)
        }
        dialog.setOnCancelListener {
            activity.atlasPreferences.edit().putBoolean("welcome_complete", true).apply()
        }
        render()
        show(dialog)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(paper))
            setLayout(MATCH_PARENT, MATCH_PARENT)
        }
    }

    fun sheet(title: String) = Sheet(title)

    fun mapActions(primary: View, sharing: View): LinearLayout = object : LinearLayout(activity) {
        private val gap = View(activity)

        init {
            addView(primary, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(gap, LayoutParams(0, 0, 1f))
            addView(sharing, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val loose = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            primary.measure(loose, loose)
            sharing.measure(loose, loose)
            val horizontal = primary.measuredWidth + dp(8) + sharing.measuredWidth <= MeasureSpec.getSize(widthMeasureSpec)
            val nextOrientation = if (horizontal) HORIZONTAL else VERTICAL
            if (orientation != nextOrientation) orientation = nextOrientation
            with(gap.layoutParams as LayoutParams) {
                width = if (horizontal) dp(8) else 0
                height = if (horizontal) 0 else dp(8)
                weight = if (horizontal) 1f else 0f
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    inner class Sheet(title: String) {
        val dialog = Dialog(activity)
        private val page = column().apply {
            setPadding(dp(22), dp(12), dp(22), dp(16))
            background = surface(paper, 24)
        }
        private val scroll = ScrollView(activity).apply {
            isFillViewport = true
            addView(page, MATCH_PARENT, WRAP_CONTENT)
        }

        init {
            page.addView(dragHandle())
            val heading = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
            heading.addView(text(title, 25f, bold = true).apply { markHeading(this) },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            heading.addView(android.widget.ImageButton(activity, null, android.R.attr.borderlessButtonStyle).apply {
                contentDescription = "Close"
                setImageResource(R.drawable.ic_map_close)
                setColorFilter(ink)
                setOnClickListener { dialog.dismiss() }
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            page.addView(heading, item(top = 10))
            dialog.setContentView(scroll)
        }

        fun section(title: String) {
            page.addView(text(title, 13f, muted, true).apply { markHeading(this) }, item(top = 16))
        }

        fun note(message: String) {
            page.addView(text(message, 16f, muted), item(top = 8))
        }

        fun content(view: View) {
            page.addView(view, item(top = 8))
        }

        fun primary(title: String, enabled: Boolean = true, action: () -> Unit) {
            page.addView(button(title, primary = true, action).apply {
                isEnabled = enabled
                alpha = if (enabled) 1f else 0.45f
            }, item(top = 16))
        }

        fun choice(label: String, value: String, icon: Int, emphasizeLabel: Boolean = false, action: () -> Unit) {
            val control = LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(58)
                isFocusable = true
                contentDescription = "$label, $value"
                background = RippleDrawable(ColorStateList.valueOf(0x23718383), null, surface(Color.WHITE, 10))
                setOnClickListener { action() }
                addView(android.widget.ImageView(activity).apply {
                    setImageResource(icon)
                    setColorFilter(ink)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(12) })
                addView(column().apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    addView(if (emphasizeLabel) text(label, 17f, bold = true) else text(label, 13f, muted))
                    addView(if (emphasizeLabel) text(value, 13f, muted) else text(value, 17f, bold = true))
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }
            page.addView(control)
            divider()
        }

        fun row(title: String, detail: String? = null, action: () -> Unit) {
            page.addView(button(if (detail == null) title else "$title\n$detail", action = action).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(0, dp(9), dp(4), dp(9))
            })
            divider()
        }

        private fun divider() {
            page.addView(View(activity).apply {
                setBackgroundColor(line)
            }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)))
        }

        @Suppress("ClickableViewAccessibility")
        private fun dragHandle() = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(24))
            addView(View(activity).apply { background = surface(line, 3) },
                LinearLayout.LayoutParams(dp(32), dp(4)))
            var start = 0f
            setOnTouchListener { handle, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        start = event.rawY
                        handle.parent.requestDisallowInterceptTouchEvent(true)
                        scroll.animate().cancel()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        scroll.translationY = (event.rawY - start).coerceAtLeast(0f) * 0.65f
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        handle.parent.requestDisallowInterceptTouchEvent(false)
                        if (event.actionMasked == MotionEvent.ACTION_UP && event.rawY - start >= dp(58)) {
                            dialog.dismiss()
                        } else if (ValueAnimator.areAnimatorsEnabled()) scroll.animate().translationY(0f).setDuration(130L).start()
                        else scroll.translationY = 0f
                    }
                }
                true
            }
        }

        fun show(onDismiss: () -> Unit = {}) {
            this@AtlasUi.show(dialog, onDismiss)
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.32f)
                setGravity(Gravity.BOTTOM)
                val cap = (activity.resources.displayMetrics.heightPixels * 0.78f).toInt()
                scroll.measure(
                    View.MeasureSpec.makeMeasureSpec(activity.resources.displayMetrics.widthPixels, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST),
                )
                setLayout(MATCH_PARENT, scroll.measuredHeight)
            }
        }
    }

    fun button(value: String, primary: Boolean = false, action: () -> Unit) =
        Button(activity, null, android.R.attr.borderlessButtonStyle).apply {
            text = value
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (primary) Color.WHITE else ink)
            minimumWidth = 0
            minWidth = 0
            minimumHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            if (primary) background = RippleDrawable(
                ColorStateList.valueOf(0x33FFFFFF), surface(this@AtlasUi.action, 13), null,
            )
            setOnClickListener { action() }
        }

    fun surface(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    fun text(content: String, size: Float, color: Int = ink, bold: Boolean = false) =
        TextView(activity).apply {
            text = content
            textSize = size
            setTextColor(color)
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    private fun markHeading(view: View) {
        if (Build.VERSION.SDK_INT >= 28) view.isAccessibilityHeading = true
    }

    private fun item(top: Int, height: Int = WRAP_CONTENT) =
        LinearLayout.LayoutParams(MATCH_PARENT, height).apply { topMargin = dp(top) }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density + 0.5f).toInt()

    private data class WelcomeStep(val title: String, val body: String)

    private inner class WelcomeArt(
        context: Context, private val step: Int, private val opening: Boolean,
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val elapsedPath = Path()
        private val measure = PathMeasure()
        private var reveal = 1f
        private var animation: ValueAnimator? = null

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (opening && ValueAnimator.areAnimatorsEnabled()) animation = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 920L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    reveal = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            animation?.cancel()
            animation = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val x = width / 320f
            val y = height / 194f
            canvas.save()
            canvas.scale(x, y)
            paint.style = Paint.Style.FILL
            paint.color = if (dark) 0xFF18372F.toInt() else 0xFFDFEBE0.toInt()
            canvas.drawRoundRect(0f, 0f, 320f, 194f, 22f, 22f, paint)
            ridge(canvas, 0xFF97B19B.toInt(), -10f, 155f, 103f, 44f, 174f, 112f, 233f, 65f, 330f, 144f)
            ridge(canvas, 0xFF66896F.toInt(), -10f, 179f, 113f, 91f, 176f, 133f, 232f, 103f, 330f, 164f)
            path.rewind()
            path.moveTo(49f, 159f)
            path.cubicTo(83f, 160f, 78f, 116f, 119f, 133f)
            path.cubicTo(172f, 157f, 181f, 96f, 231f, 113f)
            path.quadTo(254f, 125f, 275f, 85f)
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = 3.5f
            paint.color = if (step == 0) 0xFF244A40.toInt() else 0xFFD4FF24.toInt()
            elapsedPath.rewind()
            measure.setPath(path, false)
            measure.getSegment(0f, measure.length * reveal, elapsedPath, true)
            canvas.drawPath(elapsedPath, paint)
            paint.color = 0xFF244A40.toInt()
            if (step > 0) {
                paint.style = Paint.Style.FILL
                canvas.drawCircle(119f, 133f, 9f, paint)
                canvas.drawCircle(231f, 113f, 9f, paint)
            }
            if (step == 2) {
                paint.style = Paint.Style.STROKE
                canvas.drawCircle(119f, 133f, 18f, paint)
                canvas.drawCircle(231f, 113f, 18f, paint)
            }
            canvas.restore()
        }

        private fun ridge(canvas: Canvas, color: Int, vararg points: Float) {
            paint.color = color
            path.rewind()
            path.moveTo(points[0], points[1])
            for (i in 2 until points.size step 2) path.lineTo(points[i], points[i + 1])
            path.lineTo(330f, 194f)
            path.lineTo(-10f, 194f)
            path.close()
            canvas.save()
            canvas.clipRoundRect()
            canvas.drawPath(path, paint)
            canvas.restore()
        }

        private fun Canvas.clipRoundRect() {
            val bounds = Path().apply {
                addRoundRect(0f, 0f, 320f, 194f, 22f, 22f, Path.Direction.CW)
            }
            clipPath(bounds)
        }
    }
}
