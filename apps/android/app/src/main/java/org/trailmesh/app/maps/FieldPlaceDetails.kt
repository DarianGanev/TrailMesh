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
    private val canPlan: () -> Boolean,
) {
    private var dialog: Dialog? = null
    private val elevations by lazy {
        activity.resources.openRawResource(R.raw.place_elevations).bufferedReader().use {
            JSONObject(it.readText())
        }
    }

    fun show(place: MountainPlace) {
        val hut = place.kind == "hut"
        val knownHut = place.id == "way/91744897"
        val sheet = atlas.sheet(place.name, translucent = false)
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
        sheet.note(listOfNotNull(type, height?.let { "$it m" }).joinToString(" · "))
        if (canPlan()) {
            sheet.primary("Plan a route") {
                sheet.dialog.dismiss()
                plan(place)
            }
        }
        if (knownHut) sheet.setting("Phone", icon = R.drawable.ic_map_hut) {
            open("tel:+359882966301", Intent.ACTION_DIAL)
        }
        sheet.setting(reportsTitle(place), icon = R.drawable.ic_atlas_reports) {
            sheet.dialog.dismiss()
            showReports(place) { show(place) }
        }
        if (knownHut) sheet.content(photos { index ->
            sheet.dialog.dismiss()
            showPhoto(index) { show(place) }
        })
        if (hut) sheet.setting("Hut information", icon = R.drawable.ic_map_hut) {
            sheet.dialog.dismiss()
            showHutInfo(place, knownHut)
        }
        show(sheet)
    }

    fun close() {
        dialog?.dismiss()
    }

    private fun showHutInfo(place: MountainPlace, knownHut: Boolean) {
        val sheet = atlas.sheet("Hut information", back = { show(place) }, translucent = false)
        if (knownHut) {
            sheet.note("The hut sits in the Malyovitsa River valley in northwestern Rila. It opened as a mountain shelter in 1934 and is a stop on the E4 trail.")
            sheet.content(photos { index ->
                sheet.dialog.dismiss()
                showPhoto(index) { showHutInfo(place, true) }
            })
            sheet.note("Call to check current accommodation, food and water.")
            sheet.row("Read more on Wikipedia") { open(HUT_ARTICLE) }
            sheet.disclosure("Sources and licenses", column().apply {
                addView(atlas.secondaryButton("Wikipedia · CC BY-SA 4.0") { open(HUT_ARTICLE) })
                addView(atlas.secondaryButton("Bulgarian Tourist Union") { open(HUT_SOURCE) })
            })
            sheet.footer(atlas.button("Call the hut", primary = true) { open("tel:+359882966301", Intent.ACTION_DIAL) })
        } else {
            sheet.note("Hut information isn’t available in this offline map.")
        }
        show(sheet)
    }

    private fun photos(openPhoto: (Int) -> Unit): View = LinearLayout(activity).apply {
        HUT_PHOTOS.forEachIndexed { index, photo ->
            addView(ImageView(activity).apply {
                setImageResource(photo.drawable)
                contentDescription = photo.description
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = atlas.surface(atlas.paper, 10)
                clipToOutline = true
                isFocusable = true
                setOnClickListener { openPhoto(index) }
            }, LinearLayout.LayoutParams(0, dp(100), 1f).apply {
                if (index > 0) marginStart = dp(8)
            })
        }
    }

    private fun showPhoto(index: Int, back: () -> Unit) {
        val photo = HUT_PHOTOS[index]
        val sheet = atlas.sheet("Hut photos", back = back, translucent = false)
        sheet.content(ImageView(activity).apply {
            setImageResource(photo.drawable)
            contentDescription = photo.description
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
        })
        fun another(index: Int) {
            sheet.dialog.dismiss()
            showPhoto(index, back)
        }
        sheet.content(atlas.mapActions(
            atlas.secondaryButton("Previous photo") { another(index - 1) }.apply { isEnabled = index > 0 },
            atlas.secondaryButton("Next photo") { another(index + 1) }.apply { isEnabled = index < HUT_PHOTOS.lastIndex },
        ))
        sheet.disclosure("Source and license", column().apply {
            addView(atlas.secondaryButton("Deyan Vasilev (Dido3) · CC BY-SA ${photo.license}") { open(photo.source) })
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
        private val HUT_PHOTOS = listOf(
            Photo(R.drawable.hut_malyovitsa_winter, "Malyovitsa hut in winter",
                "https://commons.wikimedia.org/wiki/File:H_Maliovica_IMG_3256.jpg", "4.0"),
            Photo(R.drawable.hut_malyovitsa_autumn, "Malyovitsa hut in autumn",
                "https://commons.wikimedia.org/wiki/File:Maliovica_hut_IMG_1853.jpg", "3.0"),
        )
    }
}
