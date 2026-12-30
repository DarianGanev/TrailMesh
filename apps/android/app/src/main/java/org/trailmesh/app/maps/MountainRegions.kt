package org.trailmesh.app.maps

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal sealed interface ExploreRegionState {
    data object Checking : ExploreRegionState
    data object Available : ExploreRegionState
    data object Damaged : ExploreRegionState
    data class Installing(val progress: RegionInstallProgress? = null) : ExploreRegionState
    data object Cancelling : ExploreRegionState
    data class Failed(val reason: MapError, val replace: Boolean) : ExploreRegionState
    data class Ready(val region: InstalledRegion, val style: String, val maps: List<InstalledRegion>) : ExploreRegionState {
        val coverage = maps.associate { it.manifest.id to it.manifest.bounds }
        val extent = coverage.values.run {
            BoundsE7(minOf { it.west }, minOf { it.south }, maxOf { it.east }, maxOf { it.north })
        }
        fun contains(point: MapPoint) = coverage.values.any { it.contains(point) }
    }
}

/** Survives configuration changes. The activity destroys its renderer before releasing this owner. */
internal class MountainRegions(context: android.content.Context) {
    private val root = File(context.filesDir, "offline-regions")
    private val prefs = context.getSharedPreferences("offline-maps", 0)
    val catalog = context.assets.open("guides/regions.json").bufferedReader().use {
        com.google.gson.Gson().fromJson(it, Array<MountainRegion>::class.java).toList()
    }
    var selected = catalog.firstOrNull { it.id == prefs.getString("selected", "rila") } ?: catalog.first()
        private set

    fun saved(region: MountainRegion) = File(root, "${region.id}--${region.revision}/manifest.json").isFile

    val canSwitch get() = when (state.value) {
        ExploreRegionState.Checking, ExploreRegionState.Cancelling, is ExploreRegionState.Installing -> false
        else -> !fieldRouteSession.following
    }

    fun select(next: MountainRegion) {
        if (!canSwitch || next == selected) return
        leases.forEach { it.close() }
        leases = emptyList()
        fieldRouteSession.clear()
        selected = next
        mutableState.value = ExploreRegionState.Checking
        prepare(null, false)
    }

    val fieldRouteSession = FieldRouteSession()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow<ExploreRegionState>(ExploreRegionState.Checking)
    val state: StateFlow<ExploreRegionState> = mutableState
    private var leases = emptyList<RegionLease>()
    private var install: InstallCancellation? = null

    init {
        prepare(null, false)
    }

    fun refreshAfterDiagnostics() {
        when (state.value) {
            ExploreRegionState.Available, ExploreRegionState.Damaged, is ExploreRegionState.Failed -> {
                mutableState.value = ExploreRegionState.Checking
                prepare(null, false)
            }
            else -> Unit
        }
    }

    fun download() {
        val replace = when (val current = state.value) {
            ExploreRegionState.Available -> false
            ExploreRegionState.Damaged -> true
            is ExploreRegionState.Failed -> current.replace
            else -> return
        }
        val cancellation = InstallCancellation()
        install = cancellation
        mutableState.value = ExploreRegionState.Installing()
        prepare(cancellation, replace)
    }

    fun cancelDownload() {
        val cancellation = install ?: return
        mutableState.value = ExploreRegionState.Cancelling
        cancellation.cancel()
    }

    private fun prepare(cancellation: InstallCancellation?, replace: Boolean) {
        val (id, _, revision, hash) = selected
        val directory = selected.releaseDirectory
        scope.launch {
            val opened = mutableListOf<RegionLease>()
            try {
                val ready = withContext(Dispatchers.IO) {
                    val store = RegionStore(root)
                    if (cancellation != null) {
                        val transport = HttpsAssetTransport()
                        val bytes = transport.open("${directory}manifest.json", 0).use { response ->
                            need(response.status == 200, MapError.UNAVAILABLE)
                            response.body.readNBytesBounded(262144, cancellation)
                        }
                        val manifest = RegionManifest.parse(bytes, hash)
                        need(manifest.id == id && manifest.revision == revision)
                        cancellation.check()
                        if (replace) store.remove(id, revision)
                        store.install(bytes, hash, transport, directory, cancellation) { progress ->
                            mutableState.update { current ->
                                if (current is ExploreRegionState.Installing)
                                    ExploreRegionState.Installing(progress)
                                else current
                            }
                        }
                    }
                    val acquired = store.acquire(id, revision, hash)
                    opened += acquired
                    for (other in catalog) {
                        if (other.id == id || !saved(other)) continue
                        try {
                            opened += store.acquire(other.id, other.revision, other.hash)
                        } catch (_: MapFailure) {
                            // A damaged neighbor stays available for repair from Offline maps.
                        } catch (_: java.io.IOException) {
                            continue
                        }
                    }
                    val maps = opened.map { it.region }
                    ExploreRegionState.Ready(acquired.region, connectedStyle(maps), maps)
                }
                leases = opened.toList()
                opened.clear()
                prefs.edit().putString("selected", id).apply()
                mutableState.value = ready
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val reason = (failure as? MapFailure)?.reason ?: MapError.UNAVAILABLE
                mutableState.value = when {
                    cancellation != null -> ExploreRegionState.Failed(reason, replace)
                    reason == MapError.CORRUPT -> ExploreRegionState.Damaged
                    else -> ExploreRegionState.Available
                }
            } finally {
                opened.forEach { it.close() }
                install = null
            }
        }
    }

    /** Caller destroys the map renderer before removal. The route worker closes its lease first. */
    fun removeMap(routeClosed: java.util.concurrent.Future<*>?, complete: (Boolean) -> Unit) {
        if (state.value !is ExploreRegionState.Ready) return
        mutableState.value = ExploreRegionState.Checking
        scope.launch {
            val removed = withContext(Dispatchers.IO) {
                try {
                    routeClosed?.get()
                    leases.forEach { it.close() }
                    RegionStore(root).remove(selected.id, selected.revision)
                    true
                } catch (_: Exception) {
                    false
                }
            }
            if (removed) {
                fieldRouteSession.clear()
                leases = emptyList()
                mutableState.value = ExploreRegionState.Available
            } else {
                leases.forEach { it.close() }
                leases = emptyList()
                prepare(null, false)
            }
            complete(removed)
        }
    }

    fun close() {
        install?.cancel()
        scope.cancel()
        leases.forEach { it.close() }
        leases = emptyList()
    }

    private fun java.io.InputStream.readNBytesBounded(
        limit: Int,
        cancellation: InstallCancellation,
    ): ByteArray {
        val result = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            cancellation.check()
            val count = read(buffer)
            if (count < 0) break
            need(result.size() + count <= limit)
            result.write(buffer, 0, count)
        }
        return result.toByteArray()
    }

}

internal data class MountainRegion(
    val id: String,
    val name: String,
    val revision: String,
    val hash: String,
    val latitude: Double,
    val longitude: Double,
    val megabytes: Int,
    val rilaCrossings: List<MapPoint>,
) {
    val releaseDirectory get() = "https://github.com/DarianGanev/TrailMesh/releases/download/maps-$id-$revision/"
}

// Restyle a resolved, verified pack for display without modifying its files or sources.
private fun exploreStyle(resolved: String): String {
    val style = JSONObject(resolved)
    val layers = style.getJSONArray("layers")
    for (index in 0 until layers.length()) {
        val layer = layers.getJSONObject(index)
        when (layer.getString("id")) {
            "landcover" -> layer.getJSONObject("paint").put("fill-color",
                JSONArray("""["match",["get","class"],"wood","#dcf6ef","grass","#edf9f7","#f8fbfb"]"""))
            "trail-halo" -> layer.getJSONObject("paint").put("line-color", "#ffffff")
            "paper" -> layer.getJSONObject("paint").put("background-color", "#f9fcfc")
            "mountain-relief" -> layer.getJSONObject("paint").apply {
                put("hillshade-shadow-color", "#799293")
                put("hillshade-highlight-color", "#ffffff")
                put("hillshade-exaggeration", 0.32)
            }
            "footpaths" -> layer.getJSONObject("paint").apply {
                put("line-color", "#40585c")
                put("line-width", 2.8)
                put("line-dasharray", JSONArray().put(1.85).put(1.5))
            }
            "tracks" -> layer.getJSONObject("paint").put("line-color", "#677c7b")
            "trail-names" -> {
                layer.put("minzoom", 13.5)
                layer.getJSONObject("paint").put("text-color", "#40585c")
            }
            "water" -> layer.getJSONObject("paint").put("fill-color", "#6cb6dd")
            "streams" -> layer.getJSONObject("paint").apply {
                put("line-color", "#58a6cd")
                put("line-opacity", 0.65)
                put("line-width", 1.9)
            }
            "huts", "peaks" -> {
                val layout = layer.getJSONObject("layout")
                val isHut = layer.getString("id") == "huts"
                val localName = if (isHut) "Malyovitsa Hut" else "Malyovitsa"
                val caption = JSONObject(layer.toString()).apply {
                    put("id", if (isHut) "hut-caption" else "peak-caption")
                    val name = JSONArray("""["==",["get","name:en"],"$localName"]""")
                    put("filter", optJSONArray("filter")?.let { JSONArray().put("all").put(it).put(name) } ?: name)
                    remove("paint")
                    put("layout", JSONObject().apply {
                        put("icon-image", if (isHut) "hut-caption" else "peak-caption")
                        put("icon-anchor", if (isHut) "right" else "bottom-left")
                        put("icon-offset", JSONArray(if (isHut) "[-16,0]" else "[-15,-14]"))
                        put("icon-ignore-placement", true)
                        put("icon-allow-overlap", true)
                    })
                }
                layers.put(caption)
                layout.put("text-field", JSONArray("""["format",
                    ["case",["==",["get","name:en"],"$localName"],"",
                        ["coalesce",["get","name:en"],["get","name:bg"],["get","name:latin"],["get","name"]]],{},
                    ["case",["==",["get","name:en"],"$localName"],"",
                        ["has","ele"],["concat","\n",["to-string",["get","ele"]]," m"],""],{"font-scale":0.84}]
                """))
                layout.put("icon-image", if (isHut) "trailmesh-hut" else "trailmesh-peak")
                layout.put("text-size", 14.0)
                layout.put("icon-padding", 6)
                layout.put("text-anchor", if (isHut) "right" else "bottom-left")
                layout.put("text-offset", if (isHut) JSONArray("[-1.2,0]") else JSONArray("[-0.8,-1]"))
                layout.put("text-max-width", 12)
                layout.put("text-padding", 5)
                layout.put("text-justify", if (isHut) "right" else "left")
                layout.put("text-optional", true)
                layer.getJSONObject("paint").apply {
                    put("text-color", "#10293a")
                    put("text-halo-blur", 1.0)
                    put("text-halo-width", 1.2)
                    put("text-halo-color", "#ffffff")
                }
            }
        }
    }
    // water_name starts at z14. Carry its lake point into the overview.
    style.getJSONObject("sources").put("elenino", JSONObject("""{
        "type":"geojson","data":{"type":"Feature","properties":{"name":"Elenino Lake"},
        "geometry":{"type":"Point","coordinates":[23.36876214,42.17213872]}}
    }"""))
    layers.put(JSONObject("""{
        "id":"elenino-label","type":"symbol","source":"elenino","minzoom":13.83,"maxzoom":14,
        "layout":{"icon-image":"lake-caption","icon-offset":[0,-49],"icon-ignore-placement":true}
    }"""))
    return style.toString()
}

private fun connectedStyle(maps: List<InstalledRegion>): String {
    val styles = maps.map { JSONObject(exploreStyle(it.style())) }
    val base = styles.first()
    if (styles.size == 1) return base.toString()
    val sources = base.getJSONObject("sources")
    val layers = JSONArray()
    val originals = base.getJSONArray("layers")
    for (index in 0 until originals.length()) {
        val layer = originals.getJSONObject(index)
        val source = layer.optString("source")
        if (source == "osm" || source == "terrain") {
            for (i in 1 until maps.size) {
                val suffix = ":${maps[i].manifest.id}"
                val extra = styles[i].getJSONObject("sources").optJSONObject(source) ?: continue
                sources.put(source + suffix, extra)
                layers.put(JSONObject(layer.toString()).put("source", source + suffix).put("id", layer.getString("id") + suffix))
            }
        }
        layers.put(layer)
    }
    return base.put("layers", layers).toString()
}
