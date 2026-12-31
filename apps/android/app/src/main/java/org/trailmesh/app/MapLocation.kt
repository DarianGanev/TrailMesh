package org.trailmesh.app

import android.content.Intent
import android.location.Location
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.trailmesh.app.maps.FIELD_LOCATION_REQUEST
import org.trailmesh.app.maps.FieldLocation
import org.trailmesh.app.maps.ReportPoint
import org.trailmesh.app.maps.mapPoint
import org.trailmesh.app.maps.remainingFreshMillis
import org.trailmesh.app.maps.reportAccuracy

internal fun MainActivity.locateOnMap() {
    locationRequested = true
    locationNotice?.visibility = View.GONE
    requestReportLocation { point ->
        when {
            point != null && isInsideDownloadedMap(point.point) -> centerOn(point.point)
            point != null -> showLocationNotice("Your location is outside this downloaded map.")
            !location.hasPermission() -> showLocationNotice("Location access is off. You can still search the map.", showSettings = true)
            else -> showLocationNotice("A recent location is unavailable.")
        }
    }
}

private fun MainActivity.showLocationNotice(message: String, showSettings: Boolean = false) {
    val notice = locationNotice ?: return
    notice.removeAllViews()
    notice.addView(LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(label(message, 15f).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(mapIcon(R.drawable.ic_map_close, "Dismiss location message", group = true) {
            notice.visibility = View.GONE
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
    })
    if (showSettings) {
        notice.addView(atlas.secondaryButton("Open Settings") { openLocationSettings() },
            LinearLayout.LayoutParams(-2, -2))
    }
    notice.visibility = View.VISIBLE
}

internal fun MainActivity.requestReportLocation(result: (ReportPoint?) -> Unit) {
    val fix = location.current()
    if (fix != null) {
        result(ReportPoint(fix.mapPoint(), fix.reportAccuracy()))
        return
    }
    locationOneShot = result
    startFieldLocation()
}

internal fun MainActivity.startFieldLocation() {
    if (!resumed || fieldLayers == null || (!wantsContinuousLocation && locationOneShot == null)) return
    if (!location.hasPermission()) {
        if (!locationPermissionPending) {
            locationPermissionPending = true
            requestPermissions(FieldLocation.PERMISSIONS, FIELD_LOCATION_REQUEST)
        }
        return
    }
    if (!location.start()) {
        fieldRoutes?.locationUnavailable()
        finishLocationRequest(null)
    } else if (locationOneShot != null && locationTimeout?.isActive != true) {
        locationTimeout = scope.launch {
            delay(7000L)
            finishLocationRequest(null)
        }
    }
}

internal fun MainActivity.showLocation(fix: Location) {
    val remainingMillis = fix.remainingFreshMillis()
    if (remainingMillis <= 0L) return
    val point = fix.mapPoint()
    if (wantsContinuousLocation) {
        fieldLayers?.showLocation(point)
        fieldRoutes?.onLocation(fix)
        if (chooseReportPoint == null && fieldRoutes?.let { it.following && it.centersOnLocation } == true && fix.accuracy <= 60f) {
            centerOn(point)
        }
        fixExpiry?.cancel()
        fixExpiry = scope.launch {
            delay(remainingMillis)
            fieldLayers?.showLocation(null)
            fieldRoutes?.locationUnavailable()
        }
    }
    finishLocationRequest(ReportPoint(point, fix.reportAccuracy()))
}

internal fun MainActivity.finishLocationRequest(value: ReportPoint?) {
    locationTimeout?.cancel()
    val pending = locationOneShot
    locationOneShot = null
    if (pending != null) releaseUnusedLocation()
    pending?.invoke(value)
}

internal fun MainActivity.releaseUnusedLocation() {
    if (wantsContinuousLocation || locationOneShot != null) return
    location.stop()
    fixExpiry?.cancel()
    fieldLayers?.showLocation(null)
}

private fun MainActivity.openLocationSettings() {
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}
