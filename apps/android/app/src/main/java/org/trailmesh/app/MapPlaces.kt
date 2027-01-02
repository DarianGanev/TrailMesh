package org.trailmesh.app

import android.graphics.Color
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.trailmesh.app.maps.ExploreRegionState
import org.trailmesh.app.maps.HikingRoute
import org.trailmesh.app.maps.MapFailure
import org.trailmesh.app.maps.MapPoint
import org.trailmesh.app.maps.MountainPlace
import org.trailmesh.app.maps.PlaceIndex
import org.trailmesh.app.maps.displayName
import org.trailmesh.app.maps.latLng

internal fun MainActivity.markStops(stops: List<MountainPlace>) {
    val overlay = stopOverlay ?: return
    overlay.removeAllViews()
    stops.forEachIndexed { index, place ->
        val pin = atlas.text((index + 1).toString(), 15f, Color.WHITE, true).apply {
            tag = place.point.latLng()
            contentDescription = "Stop " + (index + 1) + ", " + place.displayName
            gravity = Gravity.CENTER
            background = atlas.surface(ACCENT, 16).apply { setStroke(dp(2), Color.WHITE) }
            elevation = dp(3).toFloat()
        }
        overlay.addView(pin, dp(32), dp(32))
    }
    nativeMap?.let(::positionStops)
}

internal fun MainActivity.positionStops(map: MapLibreMap) {
    val overlay = stopOverlay ?: return
    for (index in 0 until overlay.childCount) {
        val pin = overlay.getChildAt(index)
        val point = map.projection.toScreenLocation(pin.tag as LatLng)
        pin.translationX = point.x - dp(16)
        pin.translationY = point.y - dp(16)
    }
}

internal fun MainActivity.showHikingRoute(route: HikingRoute?, fit: Boolean) {
    fieldLayers?.showRoute(route)
    val session = region.fieldRouteSession
    fieldLayers?.showGap(route?.points?.lastOrNull(), session.destination?.point?.takeIf { session.gapMeters > 0 })
    markStops(if (route == null) emptyList() else region.fieldRouteSession.stops)
    if (fit && route != null) frameRoute(route.points, if (route.elevation.size > 1) 510 else 405)
}

internal fun MainActivity.frameRoute(points: List<MapPoint>, bottom: Int) {
    if (chooseReportPoint != null || points.isEmpty() || points.all { it == points.first() }) return
    val viewport = mapView?.height ?: return
    if (viewport == 0) return
    val bounds = LatLngBounds.Builder().includes(points.map { it.latLng() }).build()
    nativeMap?.moveCamera(CameraUpdateFactory.newLatLngBounds(
        bounds, dp(40), minOf(dp(106), viewport / 5), dp(40), minOf(dp(bottom), viewport * 2 / 3),
    ))
}

internal fun MainActivity.focusPlace(place: MountainPlace, opening: Boolean) {
    mapControls?.visibility = if (opening) View.INVISIBLE else View.VISIBLE
    val map = nativeMap ?: return
    if (!opening && selectedPlace != place) return
    selectedPlace = place
    renderMapHeading()
    map.moveCamera(CameraUpdateFactory.newLatLngZoom(place.point.latLng(), maxOf(13.87, map.cameraPosition.zoom)))
    if (opening) mapView?.let { view ->
        val center = android.graphics.PointF(view.width / 2f, view.height - dp(162).toFloat())
        map.moveCamera(CameraUpdateFactory.newLatLng(map.projection.fromScreenLocation(center)))
    }
}

internal fun MainActivity.centerOn(point: MapPoint) {
    if (chooseReportPoint != null || !canView(point)) return
    nativeMap?.let { map ->
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(point.latLng(), maxOf(map.cameraPosition.zoom, 13.5)))
    }
}

internal fun MainActivity.canView(point: MapPoint): Boolean =
    isInsideDownloadedMap(point) || (mapNetwork != null &&
        point.latE7 in 408000000L..447000000L && point.lonE7 in 216000000L..291000000L)

internal fun MainActivity.isInsideDownloadedMap(point: MapPoint): Boolean =
    (region.state.value as? ExploreRegionState.Ready)?.contains(point) == true

internal fun MainActivity.loadPlaceIndex(state: ExploreRegionState.Ready): Deferred<PlaceIndex?> = scope.async(Dispatchers.IO) {
    try {
        state.region.places().merging(state.maps.drop(1).map { it.places() })
    } catch (_: java.io.IOException) {
        null
    } catch (_: MapFailure) {
        null
    }
}

internal fun MainActivity.showPlaceSearch(
    state: ExploreRegionState.Ready,
    title: String = "Find a place",
    back: (() -> Unit)? = null,
    current: (() -> Unit)? = null,
    select: (MountainPlace) -> Unit,
) {
    placeTap?.cancel()
    val sheet = atlas.sheet(title, 0.86f, back)
    val field = EditText(this).apply {
        hint = "Search places"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        setSingleLine()
        minHeight = dp(48)
        setPadding(dp(12), 0, dp(12), 0)
        setBackgroundColor(Color.TRANSPARENT)
        setTextColor(INK)
        setHintTextColor(MUTED)
    }
    val clear = mapIcon(R.drawable.ic_map_close, "Clear search", group = true) { field.text.clear() }
    clear.visibility = View.GONE
    val searchBox = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = atlas.surface(atlas.palette.tinted, 16)
        addView(android.widget.ImageView(this@showPlaceSearch).apply {
            setImageResource(R.drawable.ic_map_search)
            setColorFilter(INK)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(12) })
        addView(field, LinearLayout.LayoutParams(0, -2, 1f))
        addView(clear, LinearLayout.LayoutParams(dp(44), dp(44)))
    }
    sheet.content(searchBox)
    if (current != null) sheet.setting("Use current location", icon = R.drawable.ic_atlas_locate) {
        sheet.dialog.dismiss()
        current()
    }
    val results = column()
    sheet.content(results)
    var request: Job? = null
    val sharedIndex = fieldPlaceIndex
    val index = sharedIndex ?: loadPlaceIndex(state)
    fun search() {
        request?.cancel()
        val term = field.text.toString().trim()
        results.removeAllViews()
        clear.visibility = if (term.isEmpty()) View.GONE else View.VISIBLE
        results.addView(label("Searching…", 16f, MUTED))
        request = scope.launch {
            delay(120)
            val matches = withContext(Dispatchers.IO) {
                val local = index.await() ?: return@withContext null
                if (term.isEmpty()) return@withContext local.suggestions()
                val saved = local.search(term)
                if (mapNetwork == null || term.length < 2) return@withContext saved
                saved + assets.open("guides/bulgaria.tsv").bufferedReader().useLines { rows ->
                    rows.map { it.split('\t') }.filter { fields ->
                        fields.take(3).any { it.startsWith(term, ignoreCase = true) }
                    }.map { fields ->
                        val point = MapPoint(fields[3].toLong(), fields[4].toLong())
                        MountainPlace("map:${point.latE7}:${point.lonE7}", fields[0], emptyList(), "place", point)
                    }.filterNot { candidate -> saved.any { it.name == candidate.name } }.take(12).toList()
                }
            }
            results.removeAllViews()
            if (matches.isNullOrEmpty()) {
                results.addView(label(
                    if (matches == null) "Place search couldn’t open." else "No matching places",
                    16f, MUTED,
                ))
            } else {
                for ((position, place) in matches.withIndex()) {
                    val icon = when (place.kind) {
                        "hut", "shelter" -> R.drawable.ic_map_hut
                        "peak" -> R.drawable.ic_map_peak
                        else -> R.drawable.ic_atlas_locate
                    }
                    results.addView(atlas.detailRow(place.displayName, subtitle = if (place.displayName == place.name) placeKind(place) else place.name, icon = icon) {
                        sheet.dialog.dismiss()
                        select(place)
                    })
                    if (position < matches.lastIndex) {
                        results.addView(View(this@showPlaceSearch).apply { setBackgroundColor(LINE) },
                            LinearLayout.LayoutParams(-1, dp(1)))
                    }
                }
            }
        }
    }
    field.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = search()
        override fun afterTextChanged(s: Editable?) = Unit
    })
    field.setOnEditorActionListener { _, action, _ ->
        if (action != EditorInfo.IME_ACTION_SEARCH) false
        else {
            search()
            true
        }
    }
    search()
    sheet.show {
        request?.cancel()
        if (sharedIndex == null) index.cancel()
    }
    sheet.dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
}

private fun MainActivity.placeKind(place: MountainPlace) = when (place.kind) {
    "hut" -> "Hut"
    "peak" -> "Summit"
    "shelter" -> "Shelter"
    "water" -> "Water"
    "trailhead" -> "Trailhead"
    else -> "Place"
}
