package org.trailmesh.app

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch

private fun AtlasUi.appearanceSwitch(change: (Boolean) -> Unit) = Switch(activity).apply {
    contentDescription = "Dark appearance"
    isChecked = dark
    minHeight = dp(48)
    switchMinWidth = dp(48)
    val colors = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(action, muted),
    )
    thumbDrawable = surface(Color.WHITE, 15).apply {
        setSize(dp(29), dp(29))
        setStroke(dp(3), colors)
    }
    trackDrawable = surface(muted, 15).apply { setSize(dp(48), dp(29)) }
    trackTintList = colors
    setOnCheckedChangeListener { _, enabled -> change(enabled) }
}

internal fun AtlasUi.showLayers(back: (() -> Unit)? = null) {
    val sheet = sheet("Map layers", back = back, translucent = false)
    val prefs = activity.atlasPreferences
    val styles = LinearLayout(activity).apply {
        background = surface(palette.tinted, 26)
        setPadding(dp(4), dp(2), dp(4), dp(2))
    }
    fun display(terrain: Boolean) {
        for (index in 0..1) {
            val control = styles.getChildAt(index) as Button
            val selected = (index == 0) == terrain
            control.isSelected = selected
            val pill = InsetDrawable(surface(if (selected) paper else palette.tinted, 22), 0, dp(2), 0, dp(2))
            control.background = RippleDrawable(ColorStateList.valueOf(0x23718383), pill, null)
            control.elevation = if (selected) dp(2).toFloat() else 0f
            control.setTextColor(if (selected) ink else muted)
        }
    }
    listOf("Terrain", "Light").forEachIndexed { index, label ->
        val control = button(label) {
            prefs.edit().putBoolean("terrain", index == 0).apply()
            display(index == 0)
            layersChanged()
        }
        control.typeface = Typeface.create("sans-serif-medium", 0)
        control.minHeight = dp(48)
        control.minimumHeight = dp(48)
        styles.addView(control, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }
    display(prefs.getBoolean("terrain", true))
    sheet.content(styles)
    val layers = column()
    fun layer(key: String, name: String, icon: Int) {
        layers.addView(View(activity).apply { setBackgroundColor(line) }, MATCH_PARENT, dp(1))
        val toggle = layerSwitch(name, icon, prefs.getBoolean(key, true)) { enabled ->
            prefs.edit().putBoolean(key, enabled).apply()
            layersChanged()
        }
        layers.addView(toggle, MATCH_PARENT, WRAP_CONTENT)
    }
    layer("peaks", "Peak labels", R.drawable.cairn_mountain)
    layer("reports", "Trail reports", R.drawable.cairn_alert)
    sheet.content(layers, top = 14)
    internetRow(sheet) { showLayers(back) }
    sheet.show()
}

private fun AtlasUi.layerSwitch(name: String, icon: Int, checked: Boolean, change: (Boolean) -> Unit) =
    Switch(activity).apply {
        text = name
        textSize = 16f
        typeface = Typeface.create("sans-serif-medium", 0)
        setTextColor(ink)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        minHeight = dp(64)
        setPaddingRelative(0, dp(8), dp(1), dp(8))
        compoundDrawablePadding = dp(12)
        val symbol = activity.getDrawable(icon)?.mutate()?.apply {
            setTint(if (dark) ink else action)
            setBounds(0, 0, dp(24), dp(24))
        }
        setCompoundDrawablesRelative(symbol, null, null, null)
        background = RippleDrawable(ColorStateList.valueOf(0x23718383), null, surface(Color.WHITE, 8))
        setShowText(false)
        splitTrack = false
        switchMinWidth = dp(16)
        switchPadding = dp(12)
        trackDrawable = surface(paper, 5).apply {
            setSize(dp(16), dp(10))
            setStroke(dp(1), muted)
        }
        val dot = surface(muted, 2).apply { setSize(dp(4), dp(4)) }
        thumbDrawable = LayerDrawable(arrayOf(dot)).apply {
            setLayerInset(0, dp(2), dp(3), dp(2), dp(3))
        }
        isChecked = checked
        setOnCheckedChangeListener { _, enabled -> change(enabled) }
    }

internal fun AtlasUi.showSettings() {
    val sheet = sheet("Settings", translucent = false)
    val theme = appearanceSwitch { checked ->
        val mode = if (checked) AtlasAppearance.DARK else AtlasAppearance.LIGHT
        activity.atlasPreferences.edit().putString("appearance", mode.name).apply()
        sheet.dialog.dismiss()
        activity.intent.putExtra("restoreAppearance", "settings")
        activity.recreate()
    }
    sheet.themeRow(theme) {
        sheet.dialog.dismiss()
        showAppearance()
    }
    internetRow(sheet, ::showSettings)
    sheet.setting("Maps & downloads", icon = R.drawable.ic_atlas_maps) {
        sheet.dialog.dismiss()
        openMaps(::showSettings)
    }
    sheet.setting("Nearby exchange", icon = R.drawable.ic_atlas_nearby,
        subtitle = "Public reports and private messages") {
        sheet.dialog.dismiss()
        (activity as? MainActivity)?.showNearby()
    }
    sheet.setting("More settings", icon = R.drawable.cairn_settings,
        subtitle = "Map layers, permissions and privacy") {
        sheet.dialog.dismiss()
        showMoreSettings()
    }
    sheet.note("Map data © OpenStreetMap contributors · Boundaries by Natural Earth")
    sheet.show()
}

private fun AtlasUi.showMoreSettings() {
    val sheet = sheet("More settings", back = ::showSettings, translucent = false)
    sheet.setting("Map layers", icon = R.drawable.ic_atlas_maps) {
        sheet.dialog.dismiss()
        showLayers(::showMoreSettings)
    }
    sheet.setting("Welcome tour", icon = R.drawable.cairn_mountain) { sheet.dialog.dismiss(); showWelcome() }
    sheet.setting("Map and photo credits", icon = android.R.drawable.ic_menu_info_details,
        subtitle = "OpenStreetMap contributors and other sources") {
        sheet.dialog.dismiss()
        openCredits(::showMoreSettings)
    }
    sheet.setting("Location and Bluetooth", icon = R.drawable.cairn_locate) {
        sheet.dialog.dismiss()
        showPermissions()
    }
    sheet.setting("Private contacts", icon = android.R.drawable.ic_menu_myplaces) {
        activity.startActivity(Intent(activity, org.trailmesh.app.messaging.ContactsActivity::class.java))
    }
    sheet.setting("Sharing and privacy", icon = R.drawable.ic_atlas_nearby) {
        sheet.dialog.dismiss()
        showSharing()
    }
    sheet.setting("Appearance options", appearance.label, R.drawable.cairn_moon) {
        sheet.dialog.dismiss()
        showAppearance()
    }
    @Suppress("DEPRECATION")
    val version = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
    if (!version.isNullOrBlank()) sheet.setting("App version", version, android.R.drawable.ic_menu_view)
    if (activity.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
        sheet.setting("Developer tools", icon = android.R.drawable.ic_menu_manage) { sheet.dialog.dismiss(); openDiagnostics() }
    }
    sheet.show()
}

internal fun AtlasUi.showAppearance() {
    val modes = sheet("Appearance", back = ::showSettings)
    for (option in AtlasAppearance.entries) {
        val row = android.widget.RadioButton(activity).apply {
            text = option.label
            textSize = 16f
            setTextColor(ink)
            buttonTintList = ColorStateList.valueOf(if (dark) ink else action)
            isChecked = option == appearance
            minHeight = dp(58)
            setPaddingRelative(dp(8), 0, 0, 0)
            setOnClickListener {
                if (option != appearance) {
                    activity.atlasPreferences.edit().putString("appearance", option.name).apply()
                    modes.dialog.dismiss()
                    activity.intent.putExtra("restoreAppearance", "options")
                    activity.recreate()
                }
            }
        }
        if (option != AtlasAppearance.entries.first()) {
            modes.content(View(activity).apply { minimumHeight = dp(1); setBackgroundColor(line) }, top = 0)
        }
        modes.content(row, top = 0)
    }
    modes.show()
}

private fun AtlasUi.showPermissions() {
    val sheet = sheet("Location and Bluetooth", back = ::showSettings)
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

private fun AtlasUi.showSharing() {
    val sheet = sheet("Sharing and privacy", back = ::showSettings)
    sheet.note("Trail reports are public. Nearby can pass your report and its selected location to other hikers while TrailMesh is open.")
    sheet.setting("Saved reports", icon = R.drawable.ic_atlas_reports,
        subtitle = "View history and remove eligible expired reports") {
        sheet.dialog.dismiss()
        openSavedReports()
    }
    sheet.show()
}
