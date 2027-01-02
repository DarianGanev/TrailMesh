package org.trailmesh.app

import android.graphics.Color
import org.maplibre.android.maps.Style
import org.trailmesh.app.maps.ExploreRegionState

internal fun MainActivity.offlineStyle(state: ExploreRegionState.Ready): Style.Builder =
    Style.Builder().fromJson(mapNetwork?.let { connectedStyle(state, it) } ?: state.style)
        .withImage("hut-caption", mapCaption("Malyovitsa Hut", "1,976 m", right = true))
        .withImage("peak-caption", mapCaption("Malyovitsa Peak", "2,729 m"))
        .withImage("lake-caption", mapCaption("Elenino Lake"))
        .withImage("trailmesh-hut", requireNotNull(getDrawable(R.drawable.ic_map_hut)))
        .withImage("trailmesh-peak", requireNotNull(getDrawable(R.drawable.ic_map_peak)))

internal fun MainActivity.applyLayers() {
    val style = nativeMap?.style ?: return
    fun toggle(key: String, vararg ids: String) {
        val value = if (atlasPreferences.getBoolean(key, true)) "visible" else "none"
        val extras = (region.state.value as? ExploreRegionState.Ready)?.maps.orEmpty().drop(1)
        ids.flatMap { base -> listOf(base, "bg-$base") + extras.map { "$base:${it.manifest.id}" } }.forEach { id ->
            style.getLayer(id)?.setProperties(org.maplibre.android.style.layers.PropertyFactory.visibility(value))
        }
    }
    toggle("terrain", "mountain-relief", "malyovitsa-contours")
    toggle("peaks", "peaks", "peak-caption")
    toggle("reports", "field-report-points", "report-mark", "field-report-selection-ring")
}

// The offline glyph pack only includes the regular face.
private fun MainActivity.mapCaption(name: String, height: String? = null, right: Boolean = false): android.graphics.Bitmap {
    val scale = resources.displayMetrics.density
    val lake = height == null
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = if (lake) android.graphics.Typeface.create("serif", 2) else android.graphics.Typeface.DEFAULT_BOLD
        textSize = if (lake) 15f else 14f
        color = if (lake) 0xff296881.toInt() else 0xff10293a.toInt()
        textAlign = if (right) android.graphics.Paint.Align.RIGHT else android.graphics.Paint.Align.LEFT
        setShadowLayer(2f, 0f, 0f, Color.WHITE)
    }
    val width = kotlin.math.ceil(paint.measureText(name)).toInt() + 6
    val bitmap = android.graphics.Bitmap.createBitmap(resources.displayMetrics, dp(width), dp(if (lake) 22 else 36),
        android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.scale(scale, scale)
    val x = if (right) width - 3f else 3f
    canvas.drawText(name, x, if (lake) 16f else 15f, paint)
    if (height != null) {
        paint.typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
        paint.textSize = 12f
        canvas.drawText(height, x, 30f, paint)
    }
    return bitmap
}
