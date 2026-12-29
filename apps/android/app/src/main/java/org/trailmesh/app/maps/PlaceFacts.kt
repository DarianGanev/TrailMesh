package org.trailmesh.app.maps

import java.io.IOException
import java.io.InputStream
import org.json.JSONException
import org.json.JSONObject

data class PlaceFacts(
    val kind: String,
    val elevation: Int?,
    val summary: String?,
    val attributes: Map<String, String>,
    val nearby: List<Pair<String, Int>>,
    val article: String?,
    val image: String?,
    val wikidata: String?,
    val excerpt: Boolean,
) {
    companion object {
        fun readOptional(open: () -> InputStream): Map<String, PlaceFacts> = try {
            read(open())
        } catch (_: IOException) {
            emptyMap()
        } catch (_: JSONException) {
            emptyMap()
        }

        fun read(input: InputStream): Map<String, PlaceFacts> {
            val doc = JSONObject(input.bufferedReader().use { it.readText() })
            return doc.keys().asSequence().associateWith { key ->
                val row = doc.getJSONObject(key)
                val attributes = row.optJSONObject("attributes") ?: JSONObject()
                val nearby = row.optJSONArray("nearby")
                PlaceFacts(
                    row.getString("kind"),
                    row.optInt("elevation", Int.MIN_VALUE).takeIf { it in -500..9000 },
                    row.optString("summary").take(320).ifBlank { null },
                    attributes.keys().asSequence().sorted().take(12).associateWith {
                        attributes.getString(it).take(100)
                    },
                    List(minOf(3, nearby?.length() ?: 0)) { i ->
                        val entry = requireNotNull(nearby).getJSONObject(i)
                        entry.getString("name").take(120) to entry.getInt("metres")
                    }.filter { it.second in 1..10000 },
                    row.optString("article").takeIf {
                        it.startsWith("https://bg.wikipedia.org/wiki/") || it.startsWith("https://en.wikipedia.org/wiki/")
                    },
                    row.optString("image").takeIf { it.startsWith("https://commons.wikimedia.org/wiki/File:") },
                    row.optString("wikidata").takeIf { it.matches(Regex("Q[1-9][0-9]*")) },
                    row.optBoolean("excerpt"),
                )
            }
        }
    }
}
