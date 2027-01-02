package org.trailmesh.app

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.trailmesh.app.maps.MapPoint
import org.trailmesh.app.maps.latLng
import kotlin.math.roundToInt

internal fun MainActivity.readSketch(): List<MapPoint> =
    atlasPreferences.getString("drawnPath", null).orEmpty().split(';').mapNotNull { pair ->
        val lat = pair.substringBefore(',').toLongOrNull() ?: return@mapNotNull null
        val lon = pair.substringAfter(',').toLongOrNull() ?: return@mapNotNull null
        MapPoint(lat, lon)
    }

internal fun MainActivity.drawPath(saved: List<MapPoint> = emptyList()) {
    val controls = mapControls ?: return
    val layers = fieldLayers ?: return
    if (sketchTap != null || region.fieldRouteSession.route != null) return
    val points = saved.toMutableList()
    val visible = (0 until controls.childCount).map(controls::getChildAt).filter { it.visibility == View.VISIBLE }
    visible.forEach { it.visibility = View.INVISIBLE }
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(atlas.paper)
            cornerRadius = dp(26).toFloat()
        }
        setPadding(dp(18), dp(16), dp(18), dp(16))
    }
    fun close() {
        layers.showSketch(emptyList())
        controls.removeView(card)
        visible.forEach { it.visibility = View.VISIBLE }
        sketchTap = null
        cancelSketch = null
        updateWeather()
    }
    val title = atlas.text("Draw a path", 21f, bold = true)
    val status = atlas.text("", 14f, atlas.muted).apply { setPadding(0, dp(8), 0, dp(12)) }
    val save = atlas.button("Save", primary = true) {
        atlasPreferences.edit().putString("drawnPath", points.joinToString(";") {
            it.latE7.toString() + "," + it.lonE7
        }).apply()
        close()
    }
    fun update() {
        val meters = points.zipWithNext().sumOf { (a, b) -> a.latLng().distanceTo(b.latLng()) }.roundToInt()
        title.text = "Draw a path   $meters m"
        status.text = if (points.isEmpty()) "Tap the map to add points." else
            points.size.toString() + " points · Unverified straight segments"
        save.isEnabled = points.size >= 2
        save.alpha = if (save.isEnabled) 1f else .45f
        layers.showSketch(points)
    }
    val actions = LinearLayout(this)
    val undo = atlas.button("Undo") {
        if (points.isNotEmpty()) points.removeAt(points.lastIndex)
        update()
    }
    for (button in listOf(atlas.button("Cancel") { close() }, undo, save)) {
        actions.addView(button, LinearLayout.LayoutParams(0, dp(48), 1f))
    }
    card.addView(title)
    card.addView(status)
    card.addView(actions)
    controls.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
        setMargins(dp(10), 0, dp(10), dp(10))
    })
    cancelSketch = ::close
    sketchTap = { point ->
        if (canView(point)) {
            points.add(point)
            update()
        } else status.text = "Choose a point in an available map."
    }
    update()
    if (points.size >= 2) frameRoute(points, dp(180))
}
