package org.trailmesh.app.maps

import android.app.Activity
import android.view.View
import org.trailmesh.app.internetMode
import org.trailmesh.app.allowedNetwork
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import org.json.JSONException
import org.json.JSONObject
import org.trailmesh.app.AtlasUi
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread
import kotlin.math.roundToInt

internal data class ForecastHour(val time: Long, val temperature: Int, val precipitation: Int, val wind: Int, val gust: Int)

internal fun forecastHours(json: String, now: Long): List<ForecastHour> = try {
    val hourly = JSONObject(json).getJSONObject("hourly")
    val time = hourly.getJSONArray("time")
    val temperature = hourly.getJSONArray("temperature_2m")
    val chance = hourly.getJSONArray("precipitation_probability")
    val wind = hourly.getJSONArray("wind_speed_10m")
    val gust = hourly.getJSONArray("wind_gusts_10m")
    val size = time.length()
    val start = time.getLong(0)
    buildList {
        if (size !in 1..12 || start > now || start <= now - 43200 ||
            listOf(temperature, chance, wind, gust).any { it.length() != size }) return@buildList
        for (i in 0 until size) {
            val at = time.getLong(i)
            val degrees = temperature.optDouble(i)
            val probability = chance.optDouble(i)
            val speed = wind.optDouble(i)
            val peak = gust.optDouble(i)
            if (at != start + i * 3600 || degrees !in -100.0..70.0 || probability !in 0.0..100.0 ||
                speed !in 0.0..500.0 || peak !in 0.0..500.0) {
                clear()
                break
            }
            if (at > now - 3600) add(ForecastHour(at, degrees.roundToInt(), probability.roundToInt(), speed.roundToInt(), peak.roundToInt()))
        }
    }
} catch (_: JSONException) {
    emptyList()
}

internal class PlaceWeather(private val activity: Activity, private val atlas: AtlasUi, point: MapPoint, elevation: Int?) {
    private val cache = activity.getSharedPreferences("place-weather", 0)
    private val key = "${point.latE7}_${point.lonE7}_$elevation"
    private val url = URL("https://api.open-meteo.com/v1/forecast?latitude=${point.latE7 / 1e7}&longitude=${point.lonE7 / 1e7}" +
        (elevation?.let { "&elevation=$it" } ?: "") +
        "&hourly=temperature_2m,precipitation_probability,wind_speed_10m,wind_gusts_10m&timeformat=unixtime&forecast_hours=12")

    private fun download(): String? {
        val network = activity.allowedNetwork() ?: return null
        val connection = network.openConnection(url) as HttpURLConnection
        return try {
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            if (connection.responseCode != 200) return null
            connection.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(16385)
                var count = 0
                while (count < buffer.size) {
                    val read = reader.read(buffer, count, buffer.size - count)
                    if (read < 0) return String(buffer, 0, count)
                    count += read
                }
                null
            }
        } finally {
            connection.disconnect()
        }
    }

    suspend fun current(): ForecastHour? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val now = Instant.now().epochSecond
        val cached = forecastHours(cache.getString(key, null) ?: "{}", now).firstOrNull()
        if (cached != null && now - cache.getLong("$key.date", 0) in 0..1800) return@withContext cached
        val json = try { download() } catch (_: IOException) { null } ?: return@withContext null
        val hour = forecastHours(json, now).firstOrNull() ?: return@withContext null
        cache.edit().putString(key, json).putLong("$key.date", now).apply()
        hour
    }

    fun panel(source: () -> Unit): View {
        val panel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val table = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val status = atlas.text("", 14f, atlas.muted)
        fun render() {
            table.removeAllViews()
            val rows = forecastHours(cache.getString(key, null) ?: "{}", Instant.now().epochSecond)
            if (rows.isEmpty()) {
                table.addView(atlas.text("No forecast saved for these hours.", 15f, atlas.muted))
                return
            }
            val saved = Instant.ofEpochSecond(cache.getLong("$key.date", 0))
            val format = DateTimeFormatter.ofPattern("d MMM HH:mm").withZone(ZoneId.systemDefault())
            table.addView(atlas.text("Saved ${format.format(saved)} · phone time", 14f, atlas.muted))
            val strip = LinearLayout(activity)
            rows.forEach { row ->
                val hour = Instant.ofEpochSecond(row.time).atZone(ZoneId.systemDefault()).toLocalTime()
                strip.addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, 12, (18 * resources.displayMetrics.density).toInt(), 12)
                    addView(atlas.text(hour.toString(), 14f, atlas.muted))
                    addView(atlas.text("${row.temperature}°C", 19f, bold = true))
                    addView(atlas.text("Precip. ${row.precipitation}%\nWind ${row.wind} km/h\nGusts ${row.gust} km/h", 14f))
                })
            }
            table.addView(HorizontalScrollView(activity).apply { addView(strip) })
        }
        val tick = object : Runnable {
            override fun run() {
                render()
                table.postDelayed(this, 3600000 - System.currentTimeMillis() % 3600000)
            }
        }
        table.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = tick.run()
            override fun onViewDetachedFromWindow(view: View) {
                table.removeCallbacks(tick)
            }
        })
        panel.addView(table)
        panel.addView(atlas.text("Mountain forecasts are estimates. Loading sends this place’s coordinates and available elevation to Open-Meteo.", 14f, atlas.muted))
        panel.addView(status)
        lateinit var load: View
        load = atlas.secondaryButton("Load 12-hour forecast") {
            if (activity.allowedNetwork() == null) {
                status.text = "Check Internet access in Settings and your connection."
                return@secondaryButton
            }
            val allowed = activity.internetMode == ReportNetwork.ANY
            load.isEnabled = false
            status.text = "Loading forecast…"
            thread {
                val json = try { download() } catch (_: IOException) { null }
                val success = json != null && forecastHours(json, Instant.now().epochSecond).isNotEmpty()
                if (success) cache.edit().putString(key, json).putLong("$key.date", Instant.now().epochSecond).apply()
                activity.runOnUiThread {
                    if (!panel.isAttachedToWindow) return@runOnUiThread
                    load.isEnabled = true
                    status.text = when {
                        success -> ""
                        allowed -> "Forecast unavailable. Try again later."
                        else -> "Forecast unavailable. Check Wi-Fi or allow mobile data."
                    }
                    render()
                }
            }
        }
        panel.addView(load)
        if (activity.internetMode != ReportNetwork.OFF && Instant.now().epochSecond - cache.getLong("$key.date", 0) > 1800) {
            panel.post { if (panel.isAttachedToWindow) load.performClick() }
        }
        panel.addView(atlas.secondaryButton("Weather by Open-Meteo ↗", action = source))
        return panel
    }
}
