package org.trailmesh.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.module.http.HttpRequestUtil
import org.trailmesh.app.maps.ExploreRegionState
import org.trailmesh.app.maps.ReportNetwork
import java.io.IOException

internal val Context.internetMode: ReportNetwork
    get() = when (atlasPreferences.getString("internet", null)) {
        "WIFI" -> ReportNetwork.WIFI
        "ANY" -> ReportNetwork.ANY
        else -> ReportNetwork.OFF
    }

internal fun Context.allowedNetwork(): Network? {
    val mode = internetMode
    if (mode == ReportNetwork.OFF) return null
    val manager = getSystemService(ConnectivityManager::class.java)
    val network = manager.activeNetwork ?: return null
    val caps = manager.getNetworkCapabilities(network) ?: return null
    if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return null
    if (mode == ReportNetwork.WIFI && (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))) return null
    return network
}

internal fun AtlasUi.internetRow(sheet: AtlasUi.Sheet, back: () -> Unit) {
    sheet.setting("Internet access", icon = R.drawable.ic_atlas_wifi, subtitle = activity.internetMode.label) {
        sheet.dialog.dismiss()
        showInternet(back)
    }
}

internal fun AtlasUi.showInternet(back: () -> Unit) {
    val sheet = sheet("Internet access", back = back, translucent = false)
    sheet.note("Choose when TrailMesh can load maps across Bulgaria, update weather and receive public reports.")
    for (mode in ReportNetwork.entries) {
        val selected = activity.internetMode == mode
        val symbol = when (mode) {
            ReportNetwork.OFF -> R.drawable.ic_atlas_offline
            ReportNetwork.WIFI -> R.drawable.ic_atlas_wifi
            ReportNetwork.ANY -> R.drawable.ic_atlas_cellular
        }
        val row = detailRow(mode.label, icon = symbol, detail = if (selected) "✓" else null) {
            activity.atlasPreferences.edit().putString("internet", mode.name).apply()
            sheet.dialog.dismiss()
            (activity as? MainActivity)?.refreshInternet()
            showInternet(back)
        }
        row.isSelected = selected
        sheet.content(row, top = 0)
        sheet.content(android.view.View(activity).apply { minimumHeight = dp(1); setBackgroundColor(line) }, top = 0)
    }
    sheet.note("Publishing is optional. Nearby works without internet. Map and weather providers receive the area you view.")
    sheet.note("© OpenStreetMap contributors · OpenFreeMap · © OpenMapTiles · AWS Terrain Tiles · Open-Meteo · GeoNames (CC BY 4.0)")
    sheet.show()
}

internal fun MainActivity.refreshInternet() {
    val state = region.state.value as? org.trailmesh.app.maps.ExploreRegionState.Ready ?: return
    if (mapView == null || mapNetwork == allowedNetwork()) return
    restoredCamera = nativeMap?.cameraPosition
    render(state)
}

internal fun Context.connectedStyle(state: ExploreRegionState.Ready, network: Network): String {
    val app = applicationContext
    val client = OkHttpClient.Builder().socketFactory(network.socketFactory)
        .dns(object : okhttp3.Dns {
            override fun lookup(hostname: String) = network.getAllByName(hostname).toList()
        })
        .followRedirects(false)
        .addInterceptor { chain ->
            val url = chain.request().url
            if (app.allowedNetwork() != network || !url.isHttps ||
                !(url.host == "tiles.openfreemap.org" ||
                  url.host == "s3.amazonaws.com" && url.encodedPath.startsWith("/elevation-tiles-prod/terrarium/"))) {
                throw IOException("Map connection unavailable")
            }
            chain.proceed(chain.request())
        }.build()
    HttpRequestUtil.setOkHttpClient(client)
    val style = JSONObject(state.style)
    val extra = assets.open("guides/bulgaria-style.json").bufferedReader().use { JSONObject(it.readText()) }
    val sources = extra.getJSONObject("sources")
    for (key in sources.keys()) style.getJSONObject("sources").put(key, sources.get(key))
    val layers = style.getJSONArray("layers")
    val base = extra.getJSONArray("layers")
    val merged = JSONArray().put(layers.get(0))
    for (index in 0 until base.length()) merged.put(base.get(index))
    val paper = layers.getJSONObject(0).getJSONObject("paint").getString("background-color")
    for ((id, bounds) in state.coverage) {
        val west = bounds.west / 1e7
        val east = bounds.east / 1e7
        val south = bounds.south / 1e7
        val north = bounds.north / 1e7
        val ring = listOf(listOf(west, south), listOf(east, south), listOf(east, north),
            listOf(west, north), listOf(west, south))
        val polygon = JSONObject().put("type", "Polygon").put("coordinates", JSONArray(listOf(ring)))
        val source = "downloaded-$id"
        style.getJSONObject("sources").put(source, JSONObject().put("type", "geojson").put("data", polygon))
        merged.put(JSONObject().put("id", source).put("type", "fill").put("source", source)
            .put("paint", JSONObject().put("fill-color", paper)))
    }
    for (index in 1 until layers.length()) merged.put(layers.get(index))
    return style.put("layers", merged).toString()
}
