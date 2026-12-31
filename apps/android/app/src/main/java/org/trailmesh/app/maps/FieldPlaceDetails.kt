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
    private val position: () -> MapPoint?,
) {
    private var dialog: Dialog? = null
    private val elevations by lazy {
        activity.resources.openRawResource(R.raw.place_elevations).bufferedReader().use {
            JSONObject(it.readText())
        }
    }

    private val previews by lazy {
        activity.assets.open("guides/photos.json").bufferedReader().use {
            Gson().fromJson<Map<String, GuidePhoto>>(it, object : TypeToken<Map<String, GuidePhoto>>() {}.type)
        }
    }
    private val bundled by lazy { PlaceFacts.read(activity.assets.open("guides/details.json")) }
    private val guides by lazy { PlaceGuides.read(activity.assets) }

    private val preferences = activity.getSharedPreferences("saved-places", 0)
    val saved get() = preferences.getStringSet("ids", null).orEmpty()

    fun show(place: MountainPlace) {
        val knownHut = place.id == "way/91744897"
        val guide = guides[place.id]?.takeIf { it.kind == place.kind }
        val facts = place.facts ?: bundled[place.id]?.takeIf { it.kind == place.kind }
        val images = guide?.photos ?: listOfNotNull(previews[place.id]?.takeIf { it.source == facts?.image })
        val summit = place.kind == "peak"
        val sheet = atlas.sheet(place.displayName, translucent = false)
        sheet.mapHeader(place.id in saved) { selected ->
            preferences.edit().putStringSet("ids", if (selected) saved + place.id else saved - place.id).apply()
        }
        val height = guide?.elevation ?: facts?.elevation ?: elevations.optInt(place.id).takeIf { it > 0 }
        val type = when (place.kind) {
            "hut" -> "Mountain hut"
            "shelter" -> "Shelter"
            "peak" -> "Summit"
            "water" -> "Water source"
            "trailhead" -> "Trailhead"
            else -> "Place"
        }
        sheet.note(when {
            knownHut -> "Хижа Мальовица · Rila National Park"
            place.id == "node/274078291" -> "Връх Мальовица · Rila National Park"
            else -> type
        })
        if (images.isNotEmpty()) sheet.content(photos(images) { index ->
            sheet.dialog.dismiss()
            showPhoto(index, images, summit) { show(place) }
        })
        height?.let {
            sheet.content(atlas.detailRow("Elevation", icon = R.drawable.cairn_mountain,
                detail = "%,d m".format(java.util.Locale.US, it)))
        }
        position()?.let {
            val metres = RouteParser.distance(it, place.point).toInt()
            val distance = if (metres < 1000) "$metres m" else "%.1f km".format(metres / 1000.0)
            sheet.note("$distance away · straight line")
        }
        (guide?.summary ?: facts?.summary)?.let { sheet.note(it) }
        facts?.attributes?.forEach { (key, value) ->
            sheet.note("$key · $value")
        }
        if (knownHut) {
            sheet.row("Call the hut") { open("tel:+359882966301", Intent.ACTION_DIAL) }
            sheet.row("Bulgarian Tourist Union") { open(HUT_SOURCE) }
        }
        sheet.setting("Reports here", reportCount(place).toString() + " recent", R.drawable.cairn_message) {
            sheet.dialog.dismiss()
            showReports(place) { show(place) }
        }
        sheet.disclosure("Weather forecast", PlaceWeather(activity, atlas, place.point, height).panel {
            open("https://open-meteo.com/")
        })
        sheet.setting("Show on map", icon = R.drawable.ic_report_pin) {
            sheet.dialog.dismiss()
            focus(place, false)
        }
        if (facts != null && facts.nearby.isNotEmpty()) {
            sheet.disclosure("Nearby landmarks", column().apply {
                addView(atlas.text("Straight-line distances", 14f, atlas.muted))
                for ((name, metres) in facts.nearby) {
                    val distance = if (metres < 1000) "$metres m" else "%.1f km".format(metres / 1000.0)
                    addView(atlas.detailRow(name, detail = distance))
                }
            })
        }
        (guide?.article ?: facts?.article)?.let { url -> sheet.row("Read on Wikipedia ↗") { open(url) } }
        if (guide == null && facts?.excerpt == true) {
            sheet.row("Wikipedia contributors · CC BY-SA 4.0") { open("https://creativecommons.org/licenses/by-sa/4.0/") }
        }
        if (images.isEmpty()) facts?.image?.let { url -> sheet.row("Photo on Wikimedia Commons ↗") { open(url) } }
        facts?.wikidata?.let { id -> sheet.row("Wikidata ↗") { open("https://www.wikidata.org/wiki/$id") } }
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
            "hut", "peak", "shelter", "water", "trailhead", "place" -> true
            else -> false
        }

        fun reportsTitle(place: MountainPlace) = when (place.kind) {
            "hut" -> "Reports near the hut"
            "shelter" -> "Reports near the shelter"
            "peak" -> "Reports near the summit"
            else -> "Reports near this place"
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
