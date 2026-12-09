package org.trailmesh.app

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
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
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal val Context.atlasPreferences
    get() = getSharedPreferences("atlas", Context.MODE_PRIVATE)

internal enum class AtlasAppearance(val label: String) {
    SYSTEM("Follow device"), LIGHT("Light"), DARK("Dark"), CONTRAST("Outdoor high contrast");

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
    val paper = if (dark) 0xFF172629.toInt() else if (highContrast) Color.WHITE else 0xFFF6F8F7.toInt()
    val tinted = if (dark) 0xFF23373B.toInt() else if (highContrast) Color.WHITE else 0xFFE7EEEE.toInt()
    val ink = if (dark) 0xFFEDF5F4.toInt() else if (highContrast) Color.BLACK else 0xFF102C35.toInt()
    val muted = if (dark) 0xFFB8CBCD.toInt() else if (highContrast) Color.BLACK else 0xFF455B60.toInt()
    val line = if (dark) 0xFF405356.toInt() else if (highContrast) Color.BLACK else 0xFFCAD8D8.toInt()
    val action = if (highContrast) Color.BLACK else 0xFF164B56.toInt()

}

internal class AtlasUi(
    private val activity: Activity,
    private val openMaps: ((() -> Unit)?) -> Unit,
    private val openSavedReports: () -> Unit,
    private val openCredits: ((() -> Unit)?) -> Unit,
    private val openDiagnostics: () -> Unit,
    private val hasDownloadedMap: () -> Boolean,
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
        val sheet = sheet("Settings", 0.70f)
        sheet.section("On this phone")
        sheet.setting("Offline maps and storage", icon = R.drawable.ic_atlas_maps,
            subtitle = "Rila is downloaded".takeIf { hasDownloadedMap() }) {
            sheet.dialog.dismiss()
            openMaps(::showSettings)
        }
        sheet.setting("Location and Bluetooth", icon = R.drawable.ic_atlas_locate) {
            sheet.dialog.dismiss()
            showPermissions()
        }
        sheet.setting("Appearance", appearance.label, android.R.drawable.ic_menu_day) {
            sheet.dialog.dismiss()
            val modes = sheet("Appearance", 0.70f, ::showSettings)
            for (option in AtlasAppearance.entries) {
                modes.setting(option.label, icon = if (option == appearance) android.R.drawable.checkbox_on_background
                    else android.R.drawable.checkbox_off_background) {
                    if (option != appearance) {
                        activity.atlasPreferences.edit().putString("appearance", option.name).apply()
                        modes.dialog.dismiss()
                        activity.recreate()
                    }
                }
            }
            modes.show()
        }
        sheet.section("Your data")
        sheet.setting("Sharing and privacy", icon = R.drawable.ic_atlas_nearby) {
            sheet.dialog.dismiss()
            showSharing()
        }
        sheet.section("About TrailMesh")
        sheet.setting("How TrailMesh works", icon = android.R.drawable.ic_menu_help) { sheet.dialog.dismiss(); showWelcome() }
        sheet.setting("Map data and licences", icon = android.R.drawable.ic_menu_info_details) {
            sheet.dialog.dismiss()
            openCredits(::showSettings)
        }
        @Suppress("DEPRECATION")
        val version = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
        if (!version.isNullOrBlank()) sheet.setting("App version", version, android.R.drawable.ic_menu_view)
        if (activity.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            sheet.setting("Developer tools", icon = android.R.drawable.ic_menu_manage) { sheet.dialog.dismiss(); openDiagnostics() }
        }
        sheet.show()
    }

    private fun showPermissions() {
        val sheet = sheet("Location and Bluetooth", 0.70f, ::showSettings)
        fun hasPermission(permission: String) = activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        val location = hasPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) ||
            hasPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
        val bluetooth = Build.VERSION.SDK_INT < 31 || hasPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
        sheet.setting("Location", if (location) "Allowed" else "Off", R.drawable.ic_atlas_locate)
        sheet.note("Location shows where you are on the map and can pin a report when you choose.")
        sheet.setting("Bluetooth access", if (bluetooth) "Allowed" else "Off", R.drawable.ic_atlas_nearby)
        sheet.note("TrailMesh requests access when you start Nearby.")
        sheet.primary("Open Android Settings") {
            activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", activity.packageName, null)))
        }
        sheet.show()
    }

    private fun showSharing() {
        val sheet = sheet("Sharing and privacy", 0.70f, ::showSettings)
        sheet.note("Trail reports are public. Nearby can pass your report and its selected location to other hikers while TrailMesh is open.")
        sheet.setting("Saved reports", icon = R.drawable.ic_atlas_reports,
            subtitle = "View history and remove eligible expired reports") {
            sheet.dialog.dismiss()
            openSavedReports()
        }
        sheet.show()
    }

    fun showWelcome() {
        val steps = listOf(
            WelcomeStep("Find your way offline",
                "Download a region before you leave. Search for huts and summits and plan a hike without a connection.",
                "See how reports work"),
            WelcomeStep("See what’s changed on the trail",
                "See reports from other hikers on the map. If you spot a problem, leave a report where it happened.",
                "See how Nearby works"),
            WelcomeStep("Share with hikers nearby",
                "Start Nearby to exchange public reports with hikers around you while TrailMesh is open, even without internet.",
                "Choose a map"),
        )
        var stepIndex = 0
        var playOpening = true
        val dialog = Dialog(activity)
        val screen = column().apply { setBackgroundColor(paper); setPadding(dp(24), 0, dp(24), dp(12)) }
        val controls = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val scroll = ScrollView(activity)
        val page = column().apply { setPadding(0, dp(24), 0, dp(24)) }
        scroll.addView(page, MATCH_PARENT, WRAP_CONTENT)
        val footer = column()
        screen.addView(controls, item(top = 0))
        screen.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        screen.addView(footer, item(top = 12))
        dialog.setContentView(screen)
        fun finish(browse: Boolean) {
            activity.atlasPreferences.edit().putBoolean("welcome_complete", true).apply()
            dialog.dismiss()
            if (browse) openMaps(null)
        }
        fun render() {
            page.removeAllViews()
            controls.removeAllViews()
            footer.removeAllViews()
            val back = backButton { stepIndex--; render() }.apply {
                visibility = if (stepIndex == 0) View.INVISIBLE else View.VISIBLE
            }
            controls.addView(back)
            controls.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
            controls.addView(button("Explore first") { finish(false) })
            val step = steps[stepIndex]
            val art = FrameLayout(activity)
            val metrics = activity.resources.displayMetrics
            val heightBudget = (metrics.heightPixels - dp(410)).coerceAtLeast(dp(164))
            val width = minOf(dp(300), metrics.widthPixels - dp(48), (heightBudget * 393f / 500).toInt())
                .coerceAtLeast(1)
            art.addView(WelcomeArt(activity, stepIndex, playOpening), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            val attribution = column().apply {
                background = surface(paper, 12)
                setPadding(dp(8), dp(2), dp(8), dp(2))
                fun credit(label: String, url: String) {
                    addView(text(label, 11f).apply {
                        minimumHeight = dp(22)
                        gravity = Gravity.CENTER_VERTICAL
                        setOnClickListener {
                            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }
                    })
                }
                credit("© OpenStreetMap", "https://www.openstreetmap.org/copyright")
                credit("Terrain credits", "https://github.com/tilezen/joerd/blob/master/docs/attribution.md")
            }
            art.addView(attribution, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
                marginStart = dp(6)
                bottomMargin = dp(6)
            })
            page.addView(art, LinearLayout.LayoutParams(width, (width * 500f / 393).toInt()).apply { gravity = Gravity.CENTER_HORIZONTAL })
            playOpening = false
            page.addView(text(step.title, 34f, bold = true).apply { markHeading(this) }, item(top = 18))
            page.addView(text(step.body, 20f, muted), item(top = 18))
            val progress = android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = steps.size
                progress = stepIndex + 1
                progressTintList = ColorStateList.valueOf(action)
                progressBackgroundTintList = ColorStateList.valueOf(line)
                contentDescription = "Welcome, step ${stepIndex + 1} of ${steps.size}"
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            }
            page.addView(progress, item(top = 18, height = dp(4)))
            footer.addView(button(step.action, primary = true) {
                if (stepIndex == steps.lastIndex) finish(true) else { stepIndex++; render() }
            })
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

    fun sheet(title: String, fraction: Float? = null, back: (() -> Unit)? = null, translucent: Boolean = true) =
        Sheet(title, fraction, back, translucent)

    fun mapActions(primary: View, sharing: View, spread: Boolean = true): LinearLayout = object : LinearLayout(activity) {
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
            val horizontal = primary.visibility == View.GONE ||
                primary.measuredWidth + dp(8) + sharing.measuredWidth <= MeasureSpec.getSize(widthMeasureSpec)
            val nextOrientation = if (horizontal) HORIZONTAL else VERTICAL
            if (orientation != nextOrientation) orientation = nextOrientation
            with(gap.layoutParams as LayoutParams) {
                width = if (horizontal) dp(8) else 0
                height = if (horizontal) 0 else dp(8)
                weight = if (horizontal && spread) 1f else 0f
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    inner class Sheet(title: String, private val fraction: Float?, back: (() -> Unit)?, private val translucent: Boolean) {
        val dialog = Dialog(activity, if (dark) R.style.TrailMeshAtlasSheetDark else R.style.TrailMeshAtlasSheet)
        private val page = column().apply {
            setPadding(dp(20), dp(10), dp(20), dp(10))
        }
        private val scroll = ScrollView(activity).apply {
            addView(page, MATCH_PARENT, WRAP_CONTENT)
        }
        private val frame = column().apply { background = surface(paper, 26) }
        private val footer = column().apply { visibility = View.GONE }
        private val tallDisplay = activity.resources.configuration.screenHeightDp >= 780
        private val close = headerButton("Close", R.drawable.ic_map_close, dialog::dismiss)
        private val headingTitle = text(title, 22f, bold = true).apply { markHeading(this) }

        init {
            frame.addView(dragHandle())
            val heading = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
            if (back != null) {
                heading.addView(headerButton("Back", R.drawable.ic_atlas_back) {
                    dialog.dismiss()
                    back()
                }.apply {
                    background = RippleDrawable(
                        ColorStateList.valueOf(0x23718383),
                        InsetDrawable(surface(palette.tinted, 18).apply {
                            setStroke(dp(1), line)
                        }, dp(6)),
                        null,
                    )
                }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(4) })
                dialog.setOnCancelListener { back() }
            }
            heading.addView(headingTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            heading.addView(close, LinearLayout.LayoutParams(dp(48), dp(48)))
            heading.setPadding(dp(if (back == null) 20 else 8), 0, dp(12), 0)
            frame.addView(heading)
            frame.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f))
            frame.addView(footer)
            dialog.setContentView(frame)
        }

        private fun headerButton(label: String, icon: Int, click: () -> Unit) =
            android.widget.ImageButton(activity, null, android.R.attr.borderlessButtonStyle).apply {
                contentDescription = label
                setImageResource(icon)
                setColorFilter(ink)
                setOnClickListener { click() }
            }

        fun updateTitle(title: String) {
            if (headingTitle.text.toString() != title) headingTitle.text = title
        }

        fun refreshSize() {
            if (fraction == null) frame.post { sizeWindow() }
        }

        fun setDismissEnabled(enabled: Boolean) {
            close.isEnabled = enabled
            dialog.setCancelable(enabled)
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

        fun footer(view: View) {
            footer.removeAllViews()
            footer.addView(View(activity).apply { setBackgroundColor(line) },
                LinearLayout.LayoutParams(MATCH_PARENT, dp(1)))
            footer.addView(view, item(top = 8).apply {
                marginStart = dp(20)
                marginEnd = dp(20)
                bottomMargin = dp(if (tallDisplay) 32 else 8)
            })
            footer.visibility = View.VISIBLE
        }

        fun setting(title: String, detail: String? = null, icon: Int, subtitle: String? = null, click: (() -> Unit)? = null) {
            page.addView(detailRow(title, subtitle, icon, detail, click))
            divider()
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

        fun disclosure(title: String, body: View): View {
            divider()
            val label = text(title, 17f)
            val arrow = text("›", 24f, muted)
            val control = LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                isFocusable = true
                addView(label, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(arrow)
                arrow.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setOnClickListener {
                    val expanded = body.visibility != View.VISIBLE
                    body.visibility = if (expanded) View.VISIBLE else View.GONE
                    arrow.rotation = if (expanded) 90f else 0f
                    isSelected = expanded
                    refreshSize()
                }
            }
            body.visibility = View.GONE
            page.addView(control)
            page.addView(body)
            return control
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
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(18))
            addView(View(activity).apply { background = surface(line, 3) },
                LinearLayout.LayoutParams(dp(32), dp(4)))
            var start = 0f
            setOnTouchListener { handle, event ->
                if (!close.isEnabled) return@setOnTouchListener false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        start = event.rawY
                        handle.parent.requestDisallowInterceptTouchEvent(true)
                        frame.animate().cancel()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        frame.translationY = (event.rawY - start).coerceAtLeast(0f) * 0.65f
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        handle.parent.requestDisallowInterceptTouchEvent(false)
                        if (event.actionMasked == MotionEvent.ACTION_UP && event.rawY - start >= dp(58)) {
                            dialog.dismiss()
                        } else if (event.actionMasked == MotionEvent.ACTION_UP && event.rawY - start <= -dp(28)) {
                            frame.translationY = 0f
                            dialog.window?.setLayout(dialog.window?.attributes?.width ?: MATCH_PARENT,
                                (activity.resources.displayMetrics.heightPixels * 0.90f).toInt())
                        } else if (ValueAnimator.areAnimatorsEnabled()) frame.animate().translationY(0f).setDuration(130L).start()
                        else frame.translationY = 0f
                    }
                }
                true
            }
        }

        fun show(onDismiss: () -> Unit = {}) {
            var removeBlurListener: (() -> Unit)? = null
            this@AtlasUi.show(dialog) {
                removeBlurListener?.invoke()
                onDismiss()
            }
            dialog.window?.apply {
                val sheetBackground = surface(paper, 26)
                frame.background = null
                setBackgroundDrawable(sheetBackground)
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.32f)
                if (Build.VERSION.SDK_INT >= 31 && translucent && appearance != AtlasAppearance.CONTRAST) {
                    val manager = activity.getSystemService(WindowManager::class.java)
                    val listener = java.util.function.Consumer<Boolean> { enabled ->
                        sheetBackground.alpha = if (enabled) 218 else 255
                        setBackgroundBlurRadius(if (enabled) dp(48) else 0)
                    }
                    listener.accept(manager.isCrossWindowBlurEnabled)
                    manager.addCrossWindowBlurEnabledListener(activity.mainExecutor, listener)
                    removeBlurListener = { manager.removeCrossWindowBlurEnabledListener(listener) }
                }
                setGravity(Gravity.BOTTOM)
                attributes = attributes.apply { y = dp(8) }
            }
            sizeWindow()
        }

        private fun sizeWindow() {
            if (!dialog.isShowing) return
            val metrics = activity.resources.displayMetrics
            val width = minOf(metrics.widthPixels - dp(16), dp(560))
            val accessible = activity.resources.configuration.fontScale >= 1.4f
            val height = metrics.heightPixels
            val usableHeight = if (tallDisplay && fraction != null && !accessible) height - dp(72) else height
            val cap = (usableHeight * if (accessible) 0.90f else fraction ?: 0.78f).toInt()
            frame.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST),
            )
            dialog.window?.setLayout(width, if (fraction == null) frame.measuredHeight else cap)
        }
    }

    fun detailRow(
        title: String,
        subtitle: String? = null,
        icon: Int? = null,
        detail: String? = null,
        click: (() -> Unit)? = null,
    ) = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(44)
        setPadding(0, dp(7), 0, dp(7))
        if (icon != null) addView(android.widget.ImageView(activity).apply {
            setImageResource(icon)
            setColorFilter(muted)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) })
        val config = activity.resources.configuration
        val stackDetail = config.fontScale >= 1.4f || (config.screenWidthDp < 360 && config.fontScale > 1f)
        val trailingDetail = detail?.let { text(it, 15f, muted).apply { fontFeatureSettings = "tnum" } }
        addView(column().apply {
            addView(text(title, 17f, bold = true))
            if (subtitle != null) addView(text(subtitle, 15f, muted))
            if (stackDetail && trailingDetail != null) addView(trailingDetail)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (!stackDetail && trailingDetail != null) {
            trailingDetail.setPaddingRelative(dp(8), 0, 0, 0)
            addView(trailingDetail)
        }
        if (click != null) {
            background = RippleDrawable(ColorStateList.valueOf(0x23718383), null, surface(Color.WHITE, 8))
            isFocusable = true
            setOnClickListener { click() }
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
            if (primary) {
                val disabled = intArrayOf(-android.R.attr.state_enabled)
                background = android.graphics.drawable.StateListDrawable().apply {
                    addState(disabled, surface(palette.tinted, 14))
                    addState(intArrayOf(), RippleDrawable(
                        ColorStateList.valueOf(0x33FFFFFF), surface(this@AtlasUi.action, 14), null,
                    ))
                }
                setTextColor(ColorStateList(arrayOf(disabled, intArrayOf()), intArrayOf(muted, Color.WHITE)))
            }
            setOnClickListener { action() }
        }

    fun surface(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    fun secondaryButton(value: String, destructive: Boolean = false, action: () -> Unit) =
        button(value, action = action).apply {
            background = RippleDrawable(
                ColorStateList.valueOf(0x23718383),
                surface(palette.tinted, 12).apply { setStroke(dp(1), line) },
                null,
            )
            val color = when {
                !destructive -> ink
                dark -> 0xFFFFB4A7.toInt()
                else -> 0xFF923B2B.toInt()
            }
            setTextColor(ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(muted, color),
            ))
        }

    fun backButton(action: () -> Unit) = secondaryButton("Back", action = action).apply {
        val chevron = activity.getDrawable(R.drawable.ic_atlas_back)?.mutate()
        chevron?.setTintList(textColors)
        chevron?.setBounds(0, 0, dp(18), dp(18))
        setCompoundDrawablesRelative(chevron, null, null, null)
        compoundDrawablePadding = dp(4)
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

    private data class WelcomeStep(val title: String, val body: String, val action: String)

    private inner class WelcomeArt(
        context: Context, private val step: Int, private val opening: Boolean,
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val terrain = BitmapFactory.decodeResource(resources, R.drawable.atlas_welcome_terrain)
        private val path = Path().apply {
            moveTo(209.9f, 140.6f)
            lineTo(204.4f, 135.9f)
            lineTo(204.1f, 128.9f)
            lineTo(194f, 132.5f)
            lineTo(168.2f, 158.1f)
            lineTo(161.4f, 160.6f)
            lineTo(162.8f, 176f)
            lineTo(143.5f, 228.4f)
        }
        private val elapsedPath = Path()
        private val measure = PathMeasure()
        private var reveal = 1f
        private var animation: ValueAnimator? = null

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (opening && ValueAnimator.areAnimatorsEnabled()) animation = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 850L
                interpolator = AccelerateDecelerateInterpolator()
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
            canvas.save()
            canvas.clipPath(Path().apply {
                addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), dp(22).toFloat(), dp(22).toFloat(), Path.Direction.CW)
            })
            canvas.scale(width / 393f, height / 500f)
            paint.isFilterBitmap = true
            canvas.drawBitmap(terrain, null, RectF(0f, 0f, 393f, 500f), paint)
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            elapsedPath.rewind()
            measure.setPath(path, false)
            measure.getSegment(0f, measure.length * reveal, elapsedPath, true)
            paint.strokeWidth = 9f
            paint.color = Color.WHITE
            canvas.drawPath(elapsedPath, paint)
            paint.strokeWidth = 5f
            paint.color = 0xFF006B85.toInt()
            canvas.drawPath(elapsedPath, paint)
            if (step == 2) {
                paint.strokeWidth = 2.5f
                paint.pathEffect = DashPathEffect(floatArrayOf(4f, 8f), 0f)
                paint.color = action
                canvas.drawPath(Path().apply { moveTo(143.5f, 228.4f); quadTo(204f, 175f, 232f, 257f) }, paint)
                paint.pathEffect = null
                marker(canvas, 232f, 257f, action, R.drawable.ic_atlas_nearby)
            }
            if (step > 0) marker(canvas, 143.5f, 228.4f, 0xFF753D21.toInt(), R.drawable.ic_atlas_reports)
            canvas.restore()
        }

        private fun marker(canvas: Canvas, x: Float, y: Float, color: Int, icon: Int) {
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            canvas.drawCircle(x, y, 18f, paint)
            paint.color = color
            canvas.drawCircle(x, y, 15f, paint)
            context.getDrawable(icon)?.mutate()?.apply {
                setTint(Color.WHITE)
                setBounds(x.toInt() - 10, y.toInt() - 10, x.toInt() + 10, y.toInt() + 10)
                draw(canvas)
            }
        }
    }
}
