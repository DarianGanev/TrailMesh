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
import android.graphics.Color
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
    val paper = if (dark) 0xFF172629.toInt() else if (highContrast) Color.WHITE else 0xFFFFFFFF.toInt()
    val tinted = if (dark) 0xFF23373B.toInt() else if (highContrast) Color.WHITE else 0xFFEFF3F8.toInt()
    val ink = if (dark) 0xFFEDF5F4.toInt() else if (highContrast) Color.BLACK else 0xFF10293F.toInt()
    val muted = if (dark) 0xFFB8CBCD.toInt() else if (highContrast) Color.BLACK else 0xFF49627B.toInt()
    val line = if (dark) 0xFF405356.toInt() else if (highContrast) Color.BLACK else 0xFFD9E3EF.toInt()
    val action = if (highContrast) Color.BLACK else 0xFF164EC7.toInt()

}

internal class AtlasUi(
    private val activity: Activity,
    private val openMaps: ((() -> Unit)?) -> Unit,
    private val openSavedReports: () -> Unit,
    private val openCredits: ((() -> Unit)?) -> Unit,
    private val openDiagnostics: () -> Unit,
    private val hasDownloadedMap: () -> Boolean,
    private val layersChanged: () -> Unit = {},
    private val mapHeaderVisible: (Boolean) -> Unit = {},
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
    private var headerOwner: Dialog? = null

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

    fun showLayers(back: (() -> Unit)? = null) {
        val sheet = sheet("Map layers", back = back)
        for ((key, name) in listOf("terrain" to "Terrain shading", "peaks" to "Peak labels", "reports" to "Trail reports")) {
            sheet.content(android.widget.Switch(activity).apply {
                text = name
                textSize = 16f
                setTextColor(ink)
                minimumHeight = dp(50)
                isChecked = activity.atlasPreferences.getBoolean(key, true)
                setOnCheckedChangeListener { _, checked ->
                    activity.atlasPreferences.edit().putBoolean(key, checked).apply()
                    layersChanged()
                }
            })
        }
        sheet.setting("Offline maps", icon = R.drawable.cairn_map) {
            sheet.dialog.dismiss()
            openMaps { showLayers(back) }
        }
        sheet.show()
    }

    fun showSettings() {
        val sheet = sheet("Settings", 0.78f, translucent = false)
        sheet.settingsGroup("Maps")
        sheet.setting("Offline maps and storage", icon = R.drawable.cairn_map,
            subtitle = "Rila is downloaded".takeIf { hasDownloadedMap() }) {
            sheet.dialog.dismiss()
            openMaps(::showSettings)
        }
        sheet.setting("Map layers", icon = R.drawable.ic_atlas_maps) {
            sheet.dialog.dismiss()
            showLayers(::showSettings)
        }
        sheet.settingsGroup("On this phone")
        sheet.setting("Location and Bluetooth", icon = R.drawable.cairn_locate) {
            sheet.dialog.dismiss()
            showPermissions()
        }
        sheet.setting("Appearance", appearance.label, R.drawable.cairn_moon) {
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
        sheet.settingsGroup("Your data")
        sheet.setting("Sharing and privacy", icon = R.drawable.ic_atlas_nearby) {
            sheet.dialog.dismiss()
            showSharing()
        }
        sheet.settingsGroup("About Cairn")
        sheet.setting("Welcome tour", icon = R.drawable.cairn_mountain) { sheet.dialog.dismiss(); showWelcome() }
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
        var stepIndex = 0
        val dialog = Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar)
        if (Build.VERSION.SDK_INT >= 30) {
            dialog.window?.setDecorFitsSystemWindows(false)
        }
        val container = FrameLayout(activity)
        dialog.setContentView(container)
        fun finish() {
            activity.atlasPreferences.edit().putBoolean("welcome_complete", true).apply()
            dialog.dismiss()
        }
        fun render() {
            container.removeAllViews()
            val back: (() -> Unit)? = if (stepIndex == 0) null else ({ stepIndex--; render() })
            container.addView(CairnWelcome(activity, palette.dark, stepIndex, back, ::finish) {
                if (stepIndex == 4) finish() else {
                    stepIndex++
                    render()
                }
            })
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
                weight = 0f
            }
            if (spread) {
                for (button in listOf(primary, sharing)) {
                    val params = button.layoutParams as LayoutParams
                    params.width = if (horizontal) WRAP_CONTENT else MATCH_PARENT
                    params.weight = if (horizontal) 1f else 0f
                }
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
        private val frame = column().apply { background = surface(paper, 30) }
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
                background = InsetDrawable(surface(palette.tinted, 24), dp(2))
                contentDescription = label
                setImageResource(icon)
                setPadding(dp(11), dp(11), dp(11), dp(11))
                setColorFilter(ink)
                setOnClickListener { click() }
            }

        fun mapHeader(saved: Boolean, clearRoute: (() -> Unit)? = null, toggle: (Boolean) -> Unit) {
            val root = android.widget.FrameLayout(activity)
            val heading = headingTitle.parent as LinearLayout
            heading.removeView(close)
            val nav = LinearLayout(activity).apply {
                val backLabel = if (clearRoute == null) "Back" else "Clear route"
                addView(headerButton(backLabel, R.drawable.ic_atlas_back) {
                    dialog.dismiss()
                    clearRoute?.invoke()
                }, dp(44), dp(44))
                addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
                val bookmark = headerButton("Save", R.drawable.cairn_bookmark) {}
                fun display(value: Boolean) {
                    bookmark.isSelected = value
                    bookmark.contentDescription = when {
                        clearRoute != null -> if (value) "Remove saved route" else "Save route"
                        value -> "Remove from Saved"
                        else -> "Save"
                    }
                    bookmark.setColorFilter(if (value) action else ink)
                    bookmark.background = surface(if (value) palette.tinted else paper, 22)
                }
                display(saved)
                bookmark.setOnClickListener {
                    display(!bookmark.isSelected)
                    toggle(bookmark.isSelected)
                }
                addView(bookmark, dp(44), dp(44))
            }
            (frame.parent as? android.view.ViewGroup)?.removeView(frame)
            root.addView(frame, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            root.addView(nav, android.widget.FrameLayout.LayoutParams(-1, -2).apply {
                setMargins(dp(4), dp(8), dp(4), 0)
            })
            dialog.setContentView(root)
            floatingHeader = true
        }

        private var floatingHeader = false

        fun routeHeading(origin: String, image: Int?) {
            val row = headingTitle.parent as LinearLayout
            row.removeView(headingTitle)
            row.addView(column().apply {
                addView(headingTitle, MATCH_PARENT, WRAP_CONTENT)
                addView(text("From $origin", 15f, muted))
            }, 0, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (image != null) {
                row.addView(android.widget.ImageView(activity).apply {
                    setImageResource(image)
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    background = surface(palette.tinted, 12)
                    clipToOutline = true
                }, dp(64), dp(54))
            }
            row.setPadding(dp(20), dp(6), dp(20), dp(4))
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
            footer.addView(view, item(top = 8).apply {
                marginStart = dp(20)
                marginEnd = dp(20)
                bottomMargin = dp(20)
            })
            footer.visibility = View.VISIBLE
        }

        private var settingsCard: LinearLayout? = null

        fun settingsGroup(title: String) {
            page.addView(text(title, 14f, muted, true).apply {
                setPaddingRelative(dp(12), 0, 0, 0)
                markHeading(this)
            }, item(top = if (settingsCard == null) 4 else 22))
            settingsCard = column().apply {
                background = surface(paper, 20)
                setPadding(dp(16), 0, dp(16), 0)
                page.addView(this, item(top = 8))
            }
        }

        fun setting(title: String, detail: String? = null, icon: Int, subtitle: String? = null, click: (() -> Unit)? = null) {
            val row = detailRow(title, subtitle, icon, detail, click)
            val card = settingsCard
            if (card == null) {
                page.addView(row)
                divider()
                return
            }
            if (card.childCount > 0) card.addView(View(activity).apply { setBackgroundColor(line) }, MATCH_PARENT, dp(1))
            if (click != null) row.addView(android.widget.ImageView(activity).apply {
                setImageResource(R.drawable.ic_atlas_back)
                rotation = 180f
                setColorFilter(muted)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(8) })
            card.addView(row, MATCH_PARENT, WRAP_CONTENT)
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
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = RippleDrawable(ColorStateList.valueOf(0x23718383), surface(palette.tinted, 16), null)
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
            page.addView(control, item(4))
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
                minimumHeight = dp(52)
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
                LinearLayout.LayoutParams(dp(32), dp(0)))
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
                if (headerOwner === dialog) {
                    headerOwner = null
                    mapHeaderVisible(false)
                }
                onDismiss()
            }
            dialog.window?.apply {
                val sheetBackground = surface(if (settingsCard == null) paper else palette.tinted, 30)
                if (floatingHeader) {
                    if (Build.VERSION.SDK_INT >= 30) insetsController?.setSystemBarsAppearance(8, 8)
                    setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                    headingTitle.textSize = 26f
                    headerOwner = dialog
                    mapHeaderVisible(true)
                } else {
                    frame.background = null
                    setBackgroundDrawable(sheetBackground)
                }
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0f)
                if (Build.VERSION.SDK_INT >= 31 && !floatingHeader && translucent && appearance != AtlasAppearance.CONTRAST) {
                    val manager = activity.getSystemService(WindowManager::class.java)
                    val listener = java.util.function.Consumer<Boolean> { enabled ->
                        sheetBackground.alpha = if (enabled) 251 else 255
                        setBackgroundBlurRadius(if (enabled) dp(48) else 0)
                    }
                    listener.accept(manager.isCrossWindowBlurEnabled)
                    manager.addCrossWindowBlurEnabledListener(activity.mainExecutor, listener)
                    removeBlurListener = { manager.removeCrossWindowBlurEnabledListener(listener) }
                }
                setGravity(Gravity.BOTTOM)
                attributes = attributes.apply { y = dp(12) }
            }
            sizeWindow()
        }

        private fun sizeWindow() {
            if (!dialog.isShowing) return
            val metrics = activity.resources.displayMetrics
            val width = minOf(metrics.widthPixels - dp(24), dp(560))
            val accessible = activity.resources.configuration.fontScale >= 1.4f
            val height = metrics.heightPixels
            val usableHeight = if (tallDisplay && fraction != null && !accessible) height - dp(72) else height
            val cap = (usableHeight * if (accessible) 0.90f else fraction ?: 0.78f).toInt()
            frame.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST),
            )
            if (floatingHeader) {
                val available = height - dp(54)
                frame.layoutParams = frame.layoutParams.apply {
                    this.height = minOf(frame.measuredHeight, available - dp(80))
                }
                dialog.window?.setLayout(width, available)
            } else dialog.window?.setLayout(width, if (fraction == null) frame.measuredHeight else cap)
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
        minimumHeight = dp(58)
        setPadding(0, dp(7), 0, dp(7))
        if (icon != null) addView(android.widget.ImageView(activity).apply {
            setImageResource(icon)
            setColorFilter(if (dark) ink else action)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) })
        val config = activity.resources.configuration
        val stackDetail = config.fontScale >= 1.4f || (config.screenWidthDp < 360 && config.fontScale > 1f)
        val trailingDetail = detail?.let { text(it, 15f, muted).apply { fontFeatureSettings = "tnum" } }
        addView(column().apply {
            addView(text(title, 16f).apply { typeface = Typeface.create("sans-serif-medium", 0) })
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
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (primary) Color.WHITE else ink)
            minimumWidth = 0
            minWidth = 0
            minimumHeight = dp(52)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            if (primary) {
                val disabled = intArrayOf(-android.R.attr.state_enabled)
                background = android.graphics.drawable.StateListDrawable().apply {
                    addState(disabled, surface(palette.tinted, 32))
                    addState(intArrayOf(), RippleDrawable(
                        ColorStateList.valueOf(0x33FFFFFF), surface(this@AtlasUi.action, 32), null,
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
                surface(if (destructive && !dark) 0xFFFFEFEB.toInt() else palette.tinted, 32),
                null,
            )
            val color = when {
                !destructive -> if (dark) ink else this@AtlasUi.action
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
}
