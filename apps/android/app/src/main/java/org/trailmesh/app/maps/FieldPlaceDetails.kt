package org.trailmesh.app.maps

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONObject
import org.trailmesh.app.AtlasUi
import org.trailmesh.app.R

internal class FieldPlaceDetails(
    private val activity: Activity,
    private val atlas: AtlasUi,
    private val showReports: (MountainPlace, () -> Unit) -> Unit,
    private val plan: (MountainPlace) -> Unit,
    private val focus: (MountainPlace, Boolean) -> Unit,
    private val reportCount: (MountainPlace) -> Int,
    private val canPlan: () -> Boolean,
) {
    private var dialog: Dialog? = null
    private val elevations by lazy {
        activity.resources.openRawResource(R.raw.place_elevations).bufferedReader().use {
            JSONObject(it.readText())
        }
    }

    private val guides by lazy { PlaceGuides.read(activity.assets) }

    private val preferences = activity.getSharedPreferences("saved-places", 0)
    val saved get() = preferences.getStringSet("ids", null).orEmpty()

    fun show(place: MountainPlace) {
        val knownHut = place.id == "way/91744897"
        val guide = guides[place.id]?.takeIf { it.kind == place.kind }
        val summit = place.kind == "peak"
        val sheet = atlas.sheet(place.displayName, translucent = false)
        sheet.mapHeader(place.id in saved) { selected ->
            preferences.edit().putStringSet("ids", if (selected) saved + place.id else saved - place.id).apply()
        }
        val height = guide?.elevation ?: elevations.optInt(place.id).takeIf { it > 0 }
        val type = when (place.kind) {
            "hut" -> "Mountain hut"
            "shelter" -> "Shelter"
            else -> "Summit"
        }
        sheet.note(when {
            knownHut -> "РҐРёР¶Р° РњР°Р»СЊРѕРІРёС†Р° В· Rila National Park"
            summit -> "Р’СЂСЉС… РњР°Р»СЊРѕРІРёС†Р° В· Rila National Park"
            else -> type
        })
        if (guide != null && guide.photos.isNotEmpty()) sheet.content(photos(guide.photos) { index ->
            sheet.dialog.dismiss()
            showPhoto(index, guide.photos, summit) { show(place) }
        })
        height?.let {
            sheet.content(atlas.detailRow("Elevation", icon = R.drawable.cairn_mountain,
                detail = "%,d m".format(java.util.Locale.US, it)))
        }
        guide?.let { sheet.note(it.summary) }
        if (knownHut) {
            sheet.row("Call the hut") { open("tel:+359882966301", Intent.ACTION_DIAL) }
            sheet.row("Bulgarian Tourist Union") { open(HUT_SOURCE) }
        }
        sheet.setting("Reports here", reportCount(place).toString() + " recent", R.drawable.cairn_message) {
            sheet.dialog.dismiss()
            showReports(place) { show(place) }
        }
        sheet.setting("Show on map", icon = R.drawable.ic_report_pin) {
            sheet.dialog.dismiss()
            focus(place, false)
        }
        if (guide != null) sheet.row("Read on Wikipedia ↗") { open(guide.article) }
        if (canPlan()) sheet.footer(atlas.button("Plan a hike", primary = true) {
            sheet.dialog.dismiss()
            plan(place)
        })
        focus(place, true)
        dialog = sheet.dialog
        sheet.show {
            if (dialog === sheet.dialog) dialog = null
            activity.window.decorView.post { if (dialog == null) focus(place, false) }
        }
    }

    fun close() {
        dialog?.dismiss()
    }

    private fun photos(images: List<GuidePhoto>, openPhoto: (Int) -> Unit): View = LinearLayout(activity).apply {
        background = atlas.surface(atlas.paper, 16)
        clipToOutline = true
        images.forEachIndexed { index, photo ->
            addView(ImageView(activity).apply {
                display(photo)
                contentDescription = photo.caption
                scaleType = ImageView.ScaleType.CENTER_CROP
                isFocusable = true
                setOnClickListener { openPhoto(index) }
            }, LinearLayout.LayoutParams(0, dp(178), if (index == 0) .62f else .38f).apply {
                if (index > 0) marginStart = dp(4)
            })
        }
    }

    private fun showPhoto(index: Int, images: List<GuidePhoto>, summit: Boolean, back: () -> Unit) {
        val photo = images[index]
        val sheet = atlas.sheet(if (summit) "Summit photos" else "Hut photos", back = back, translucent = false)
        sheet.content(ImageView(activity).apply {
            display(photo)
            contentDescription = photo.caption
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
        })
        fun another(index: Int) {
            sheet.dialog.dismiss()
            showPhoto(index, images, summit, back)
        }
        if (images.size > 1) sheet.content(atlas.mapActions(
            atlas.secondaryButton("Previous photo") { another(index - 1) }.apply { isEnabled = index > 0 },
            atlas.secondaryButton("Next photo") { another(index + 1) }.apply { isEnabled = index < images.lastIndex },
        ))
        sheet.disclosure("Source and license", column().apply {
            addView(atlas.secondaryButton("${photo.credit} · Wikimedia Commons") { open(photo.source) })
            val license = photo.licenseURL
            if (license == null) addView(atlas.text(photo.license, 15f))
            else addView(atlas.secondaryButton(photo.license) { open(license) })
        })
        show(sheet)
    }

    private fun show(sheet: AtlasUi.Sheet) {
        dialog = sheet.dialog
        sheet.show { if (dialog === sheet.dialog) dialog = null }
    }

    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    private fun open(url: String, action: String = Intent.ACTION_VIEW) {
        try {
            activity.startActivity(Intent(action, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            android.widget.Toast.makeText(activity, url, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density + 0.5f).toInt()

    private fun ImageView.display(photo: GuidePhoto) {
        when (photo.asset) {
            "MalyovitsaPeak" -> setImageResource(R.drawable.malyovitsa_peak)
            "MalyovitsaValley" -> setImageResource(R.drawable.malyovitsa_valley)
            "HutMalyovitsaWinter" -> setImageResource(R.drawable.hut_malyovitsa_winter)
            "HutMalyovitsaAutumn" -> setImageResource(R.drawable.hut_malyovitsa_autumn)
            else -> context.assets.open("guides/${photo.asset}.jpg").use { setImageBitmap(BitmapFactory.decodeStream(it)) }
        }
    }

    companion object {
        fun supports(place: MountainPlace) = when (place.kind) {
            "hut", "peak", "shelter" -> true
            else -> false
        }

        fun reportsTitle(place: MountainPlace) = when (place.kind) {
            "hut" -> "Reports near the hut"
            "shelter" -> "Reports near the shelter"
            else -> "Reports near the summit"
        }

        private const val HUT_SOURCE = "https://www.btsbg.org/hizhi/hizha-malovica"
    }
}

internal data class GuidePhoto(
    val asset: String, val caption: String, val source: String,
    val credit: String, val license: String, val licenseURL: String?,
)

internal data class PlaceGuide(
    val kind: String, val article: String, val summary: String,
    val photos: List<GuidePhoto>, val elevation: Int?,
)

internal object PlaceGuides {
    fun read(assets: android.content.res.AssetManager): Map<String, PlaceGuide> =
        assets.open("guides/places.json").bufferedReader().use { reader ->
            Gson().fromJson(reader, object : TypeToken<Map<String, PlaceGuide>>() {}.type)
        }
}

internal val MountainPlace.displayName: String
    get() = when (id) {
        "way/91744897" -> "Malyovitsa Hut"
        "node/274078291" -> "Malyovitsa Peak"
        else -> name
    }
