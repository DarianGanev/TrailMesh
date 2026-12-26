package org.trailmesh.app.maps

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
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

    private val preferences = activity.getSharedPreferences("saved-places", 0)
    val saved get() = preferences.getStringSet("ids", null).orEmpty()

    fun show(place: MountainPlace) {
        val knownHut = place.id == "way/91744897"
        val summit = place.id == "node/274078291"
        val sheet = atlas.sheet(place.displayName, translucent = false)
        sheet.mapHeader(place.id in saved) { selected ->
            preferences.edit().putStringSet("ids", if (selected) saved + place.id else saved - place.id).apply()
        }
        val height = when (place.id) {
            "way/91744897" -> 1976
            "node/274078291" -> 2729
            else -> elevations.optInt(place.id).takeIf { it > 0 }
        }
        val type = when (place.kind) {
            "hut" -> "Mountain hut"
            "shelter" -> "Shelter"
            else -> "Summit"
        }
        sheet.note(when {
            knownHut -> "Хижа Мальовица · Rila National Park"
            summit -> "Връх Мальовица · Rila National Park"
            else -> type
        })
        if (knownHut || summit) sheet.content(photos(summit) { index ->
            sheet.dialog.dismiss()
            showPhoto(index, summit) { show(place) }
        })
        height?.let {
            sheet.content(atlas.detailRow("Elevation", icon = R.drawable.cairn_mountain,
                detail = "%,d m".format(java.util.Locale.US, it)))
        }
        if (knownHut) sheet.note("A mountain hut in the Malyovitsa valley, on the approach to the peak. Check the latest water and trail reports before leaving.")
        sheet.setting("Reports here", reportCount(place).toString() + " recent", R.drawable.cairn_message) {
            sheet.dialog.dismiss()
            showReports(place) { show(place) }
        }
        sheet.setting("Show on map", icon = R.drawable.ic_report_pin) {
            sheet.dialog.dismiss()
            focus(place, false)
        }
        if (knownHut || summit) sheet.row("Read on Wikipedia ↗") {
            open(if (summit) "https://bg.wikipedia.org/wiki/Мальовица" else HUT_ARTICLE)
        }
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

    private fun photos(summit: Boolean, openPhoto: (Int) -> Unit): View = LinearLayout(activity).apply {
        background = atlas.surface(atlas.paper, 16)
        clipToOutline = true
        (if (summit) PEAK_PHOTOS else HUT_PHOTOS).forEachIndexed { index, photo ->
            addView(ImageView(activity).apply {
                setImageResource(photo.drawable)
                contentDescription = photo.description
                scaleType = ImageView.ScaleType.CENTER_CROP
                isFocusable = true
                setOnClickListener { openPhoto(index) }
            }, LinearLayout.LayoutParams(0, dp(178), if (index == 0) .62f else .38f).apply {
                if (index > 0) marginStart = dp(4)
            })
        }
    }

    private fun showPhoto(index: Int, summit: Boolean, back: () -> Unit) {
        val photo = (if (summit) PEAK_PHOTOS else HUT_PHOTOS)[index]
        val sheet = atlas.sheet(if (summit) "Summit photos" else "Hut photos", back = back, translucent = false)
        sheet.content(ImageView(activity).apply {
            setImageResource(photo.drawable)
            contentDescription = photo.description
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
        })
        fun another(index: Int) {
            sheet.dialog.dismiss()
            showPhoto(index, summit, back)
        }
        sheet.content(atlas.mapActions(
            atlas.secondaryButton("Previous photo") { another(index - 1) }.apply { isEnabled = index > 0 },
            atlas.secondaryButton("Next photo") { another(index + 1) }.apply { isEnabled = index < HUT_PHOTOS.lastIndex },
        ))
        if (!summit) {
            sheet.row("Call the hut") { open("tel:+359882966301", Intent.ACTION_DIAL) }
            sheet.row("Bulgarian Tourist Union") { open(HUT_SOURCE) }
        }
        sheet.disclosure("Source and license", column().apply {
            addView(atlas.secondaryButton(if (summit) photo.license else "Deyan Vasilev (Dido3) · CC BY-SA ${photo.license}") { open(photo.source) })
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

    private data class Photo(val drawable: Int, val description: String, val source: String, val license: String)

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

        private const val HUT_ARTICLE = "https://bg.wikipedia.org/wiki/Мальовица_(хижа)"
        private const val HUT_SOURCE = "https://www.btsbg.org/hizhi/hizha-malovica"
        private val PEAK_PHOTOS = listOf(
            Photo(R.drawable.malyovitsa_peak, "Malyovitsa Peak",
                "https://commons.wikimedia.org/wiki/File:Мальовица.jpg", "Mishlence · CC BY 3.0"),
            Photo(R.drawable.malyovitsa_valley, "Malyovitsa valley",
                "https://commons.wikimedia.org/wiki/File:Malyovitsa.JPG", "Preslav"),
        )
        private val HUT_PHOTOS = listOf(
            Photo(R.drawable.hut_malyovitsa_winter, "Malyovitsa hut in winter",
                "https://commons.wikimedia.org/wiki/File:H_Maliovica_IMG_3256.jpg", "4.0"),
            Photo(R.drawable.hut_malyovitsa_autumn, "Malyovitsa hut in autumn",
                "https://commons.wikimedia.org/wiki/File:Maliovica_hut_IMG_1853.jpg", "3.0"),
        ).reversed()
    }
}

internal val MountainPlace.displayName: String
    get() = when (id) {
        "way/91744897" -> "Malyovitsa Hut"
        "node/274078291" -> "Malyovitsa Peak"
        else -> name
    }
