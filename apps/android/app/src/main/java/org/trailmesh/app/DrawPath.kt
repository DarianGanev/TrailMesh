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
    val tools = FrameLayout(this)
    fun close() {
        controls.removeView(tools)
        layers.showSketch(emptyList())
        controls.removeView(card)
        visible.forEach { it.visibility = View.VISIBLE }
        sketchTap = null
        cancelSketch = null
        updateWeather()
    }
    val title = atlas.text("Draw a path", 21f, bold = true)
    val status = atlas.text("", 14f, atlas.muted).apply { setPadding(0, dp(8), 0, dp(12)) }
    val distance = atlas.text("", 15f, bold = true)
    val save = atlas.button("Save path", primary = true) {
        atlasPreferences.edit().putString("drawnPath", points.joinToString(";") {
            it.latE7.toString() + "," + it.lonE7
        }).apply()
        close()
    }
    fun update() {
        val meters = points.zipWithNext().sumOf { (a, b) -> a.latLng().distanceTo(b.latLng()) }.roundToInt()
        distance.text = "$meters m"
        status.text = points.size.toString() + " points · Unverified straight segments"
        save.isEnabled = points.size >= 2
        save.alpha = if (save.isEnabled) 1f else .45f
        layers.showSketch(points)
    }
    val cancel = mapIcon(R.drawable.ic_map_close, "Cancel") { close() }
    val undo = mapIcon(android.R.drawable.ic_menu_revert, "Undo") {
        if (points.isNotEmpty()) points.removeAt(points.lastIndex)
        update()
    }
    tools.addView(cancel, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.START))
    tools.addView(undo, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END))
    tools.addView(atlas.text("Tap to draw a path", 14f, bold = true).apply {
        background = atlas.surface(atlas.paper, 20)
        gravity = Gravity.CENTER
        setPadding(dp(14), 0, dp(14), 0)
    }, FrameLayout.LayoutParams(-2, dp(40), Gravity.CENTER))
    controls.addView(tools, FrameLayout.LayoutParams(-1, dp(44), Gravity.TOP).apply {
        setMargins(dp(12), dp(6), dp(12), 0)
    })
    val clear = atlas.secondaryButton("Clear") {
        points.clear()
        update()
    }
    val actions = atlas.mapActions(clear, save, equal = true)
    card.addView(LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        addView(distance)
    })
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
    if (points.size >= 2) frameRoute(points, 180)
}
