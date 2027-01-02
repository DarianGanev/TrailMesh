package org.trailmesh.app

import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.maplibre.android.camera.CameraUpdateFactory
import org.trailmesh.app.maps.ExploreRegionState
import org.trailmesh.app.maps.MapError
import org.trailmesh.app.maps.RegionInstallProgress

internal fun MainActivity.showFailure(state: ExploreRegionState.Failed) {
    val (title, detail) = when (state.reason) {
        MapError.CANCELLED -> "Download cancelled" to "You can download ${region.selected.name} when you’re ready."
        MapError.SPACE -> "Not enough storage" to
            "Free some space on this phone, then try again. The map needs about ${region.selected.megabytes} MB."
        MapError.CORRUPT -> "The download couldn’t be verified" to
            "Try downloading ${region.selected.name} again before you go offline."
        MapError.BUSY -> "The map is in use" to
            "Close map diagnostics and try again."
        else -> "${region.selected.name} couldn’t be downloaded" to
            "Check your internet connection and try again."
    }
    showPanel(
        title, detail,
        if (state.reason == MapError.CANCELLED) "Download ${region.selected.name}" else "Try again",
        action = region::download,
    )
    if (region.catalog.any { it != region.selected && region.saved(it) }) {
        val browse = atlas.secondaryButton("Browse offline maps") { showOfflineMaps() }
        content.addView(browse, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
    }
}

internal fun MainActivity.showDownload(progress: RegionInstallProgress?) {
    val panel = emptyPanel("Downloading ${region.selected.name}")
    progressText = label("", 16f, MUTED).also {
        it.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        panel.addView(it, itemParams(top = 12))
    }
    progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).also {
        it.max = 100
        it.progressTintList = ColorStateList.valueOf(ACCENT)
        it.indeterminateTintList = ColorStateList.valueOf(ACCENT)
        it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        panel.addView(it, itemParams(top = 18))
    }
    panel.addView(button("Cancel download", action = region::cancelDownload), itemParams(top = 14))
    updateProgress(progress)
}

internal fun MainActivity.updateProgress(progress: RegionInstallProgress?) {
    val percent = (progress as? RegionInstallProgress.Downloading)?.let {
        (it.bytes * 100L / it.total).toInt()
    }
    progressBar?.isIndeterminate = percent == null
    progressBar?.progress = percent ?: 0
    val message = when (progress) {
        RegionInstallProgress.Verifying -> "Checking downloaded files…"
        is RegionInstallProgress.Downloading -> "Download ${percent}% complete"
        null -> "Connecting…"
    }
    if (progressText?.text != message) progressText?.text = message
}

internal fun MainActivity.showPanel(
    title: String,
    detail: String,
    buttonText: String? = null,
    sizeLabel: String? = null,
    showSharing: Boolean = false,
    icon: Int? = null,
    action: () -> Unit = {},
) {
    val panel = emptyPanel(title, reserveSharing = showSharing)
    if (detail.isNotEmpty()) panel.addView(label(detail, 17f, MUTED), itemParams(top = 12))
    if (buttonText != null) {
        val submit = atlas.button(buttonText, primary = true, action).apply {
            if (icon != null) withControlIcon(icon, Color.WHITE)
        }
        panel.addView(submit, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
    }
    if (showSharing) showEmptySharingActions()
    if (sizeLabel != null) {
        panel.addView(label(sizeLabel, 14f, MUTED).apply {
            gravity = Gravity.START
        }, itemParams(top = 12))
    }
}

private fun MainActivity.emptyPanel(title: String, reserveSharing: Boolean = false): LinearLayout {
    val scroll = ScrollView(this).apply { isFillViewport = true }
    val dockSpace = when {
        !reserveSharing -> 0
        resources.configuration.screenHeightDp >= 780 -> 92
        else -> 52
    }
    val alignment = FrameLayout(this).apply { setPadding(dp(24), dp(44), dp(24), dp(44 + dockSpace)) }
    val panel = column()
    panel.addView(label(title, 34f, bold = true).apply {
        if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    })
    alignment.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
        val width = resources.displayMetrics.widthPixels - dp(48)
        if (width > dp(380)) this.width = dp(380)
    })
    scroll.addView(alignment)
    content.addView(scroll, FrameLayout.LayoutParams(-1, -1))
    return panel
}

private fun org.trailmesh.app.maps.RegionManifest.displayRegionName() =
    if (id == "rila") "Rila National Park" else name

internal fun MainActivity.showOfflineMaps(back: (() -> Unit)? = null) {
    val state = region.state.value
    val sheet = atlas.sheet("Offline maps", back = back)
    val reopen = { showOfflineMaps(back) }
    val detail = when (state) {
        is ExploreRegionState.Ready -> "Downloaded"
        is ExploreRegionState.Installing -> "Downloading"
        ExploreRegionState.Cancelling -> "Cancelling download"
        ExploreRegionState.Checking -> "Checking download"
        ExploreRegionState.Damaged -> "Needs replacement"
        else -> "${region.selected.megabytes} MB download"
    }
    val name = (state as? ExploreRegionState.Ready)?.region?.manifest?.displayRegionName()
        ?: region.selected.name
    sheet.section(if (state is ExploreRegionState.Ready) "Downloaded maps" else "Available regions")
    val subtitle = when (state) {
        is ExploreRegionState.Ready -> "Available offline"
        ExploreRegionState.Available -> "Trails, huts, and summits"
        else -> detail
    }
    sheet.setting(name, subtitle = subtitle, icon = R.drawable.cairn_map) {
        sheet.dialog.dismiss()
        when (state) {
            is ExploreRegionState.Ready -> showInstalledMap(state, reopen)
            is ExploreRegionState.Installing, ExploreRegionState.Cancelling -> Unit
            ExploreRegionState.Checking -> Unit
            else -> showMapDownload(reopen)
        }
    }
    if (region.canSwitch) {
        sheet.section("Other regions")
        for (mountain in region.catalog.filterNot { it == region.selected }) {
            val status = if (region.saved(mountain)) "Open saved map" else "View download · ${mountain.megabytes} MB"
            sheet.setting(mountain.name, subtitle = status, icon = R.drawable.cairn_map) {
                if (!region.canSwitch) return@setting
                sheet.dialog.dismiss()
                fun openRegion() {
                    if (!region.canSwitch) return
                    destroyMap()
                    restoredCamera = null
                    nearbyArea = null
                    region.select(mountain)
                    scope.launch {
                        val checked = region.state.first { it !is ExploreRegionState.Checking }
                        if (checked is ExploreRegionState.Available) region.download()
                        else if (checked is ExploreRegionState.Damaged && resumed && !isDestroyed) reopen()
                    }
                }
                if (region.saved(mountain)) openRegion()
                else {
                    val download = atlas.sheet(mountain.name, back = reopen)
                    download.note("Download trails, places and offline routing. Your other maps stay on this phone.")
                    download.primary("Download ${mountain.name} · ${mountain.megabytes} MB") {
                        download.dialog.dismiss()
                        openRegion()
                    }
                    download.show()
                }
            }
        }
    } else if (region.fieldRouteSession.following) {
        sheet.note("End your hike before changing regions.")
    }
    sheet.setting("Online world map", icon = R.drawable.cairn_map,
        subtitle = "OpenStreetMap · Uses internet data") { atlas.showWorldMap() }
    sheet.row("Map data and licences") { sheet.dialog.dismiss(); showMapCredits(reopen) }
    sheet.show()
}

private fun MainActivity.showMapDownload(back: () -> Unit) {
    val sheet = atlas.sheet(region.selected.name, back = back)
    sheet.note("Download the trails, huts, and summits in this region to use them offline.")
    sheet.primary("Download ${region.selected.name}") {
        sheet.dialog.dismiss()
        region.download()
    }
    sheet.show()
}

private fun MainActivity.showInstalledMap(state: ExploreRegionState.Ready, back: () -> Unit) {
    val bytes = state.region.manifest.files.sumOf { it.bytes }
    val size = "%.1f".format(bytes / 1_000_000.0)
    val sheet = atlas.sheet(state.region.manifest.displayRegionName(), back = back)
    sheet.note("Available offline")
    sheet.note("Includes trails, huts, and summits in the downloaded region.")
    sheet.setting("Map storage", "$size MB", R.drawable.ic_atlas_maps)
    sheet.content(atlas.secondaryButton("Show on map") {
        sheet.dialog.dismiss()
        val installed = region.state.value as? ExploreRegionState.Ready ?: return@secondaryButton
        selectedPlace = null
        val map = nativeMap
        if (map == null) {
            if (mapView == null) render(installed)
        } else {
            renderMapHeading()
            map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds(installed), dp(20)))
        }
    })
    sheet.content(atlas.secondaryButton("Remove downloaded map", destructive = true) {
        sheet.dialog.dismiss()
        AlertDialog.Builder(this)
            .setTitle("Remove the downloaded map?")
            .setMessage("You’ll need to download it again to use trails, search and routes in this region.")
            .setNegativeButton("Cancel") { _, _ -> showInstalledMap(state, back) }
            .setPositiveButton("Remove") { _, _ ->
                val routeClosed = fieldRoutes?.close()
                fieldRoutes = null
                destroyMap()
                region.removeMap(routeClosed) { removed ->
                    if (!removed && resumed && !isFinishing) AlertDialog.Builder(this)
                        .setMessage("${region.selected.name} could not be removed. Try again.")
                        .setPositiveButton("Close", null).show()
                }
            }.show()
    })
    sheet.show()
}

internal fun MainActivity.showMapCredits(back: (() -> Unit)? = null) {
    val installed = region.state.value as? ExploreRegionState.Ready
    val attribution = installed?.region?.manifest?.attribution ?: "© OpenStreetMap contributors"
    val sheet = atlas.sheet("Map and photo credits", back = back, translucent = false)
    sheet.note(attribution)
    sheet.note("Open a hut or summit photo for its source and licence.")
    sheet.row("OpenStreetMap licence") {
        openMapSource("https://www.openstreetmap.org/copyright")
    }
    sheet.row("Terrain credits") {
        openMapSource("https://github.com/tilezen/joerd/blob/master/docs/attribution.md")
    }
    sheet.show()
}

private fun MainActivity.openMapSource(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: android.content.ActivityNotFoundException) {
        val sheet = atlas.sheet("Map data and licences")
        sheet.note(url)
        sheet.show()
    }
}
