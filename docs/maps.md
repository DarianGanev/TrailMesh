# Offline maps and hiking routes

[TrailMesh documentation](../TrailMesh.md)

See the [map build](../tools/maps/README.md), [guide generation](../tools/maps/guides.md) and [place sources](../docs/place-detail-sources.md) for the current pipeline.

## 15. Offline maps and routes

After installing a region, use **Settings → Internet access** to extend the map across Bulgaria. Offline only is the default. The national layer uses [OpenFreeMap](https://openfreemap.org/) with OpenMapTiles and [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), plus [Terrain Tiles](https://registry.opendata.aws/terrain-tiles/). Downloaded maps cover this layer. Only installed routing graphs can produce hiking directions. Drawn paths connect taps with straight segments and have no navigation or estimated time.

The national search index contains selected Bulgarian place names and coordinates from [GeoNames](https://www.geonames.org/export/), filtered and reformatted under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Weather requests send the viewed area to [Open-Meteo](https://open-meteo.com/). Public reports require a [configured gateway](../gateway/README.md).

Download Rila, Pirin and Vitosha separately. Once a region is installed, the phone can render the map, search named places and calculate walking routes without a network connection or a routing account. The [region catalog](../apps/shared/guides/regions.json) identifies the available packs.

### Crossing a region boundary

For each pair of stops, the planner first checks whether one installed map covers both points. If it does, the planner tries the direct route in each matching region. Otherwise it looks for crossings shared with Rila. A hike from Pirin to Vitosha needs all three maps.

The planner ranks crossings by the sum of their distances from the two endpoints. It tries up to three combinations. Finding the fastest route among these candidates does not guarantee the shortest possible hike across all trails.

[Android route selection](../apps/android/app/src/main/java/org/trailmesh/app/maps/ConnectedRoute.kt) · [iPhone route selection](../apps/ios/Sources/TrailMeshMaps/ConnectedRoute.swift)

### Estimated walking time

Both apps estimate time along the elevation profile. Each segment contributes its horizontal distance, ascent or descent, and an allowance for steep terrain and altitude. The steepness adjustment applies to the part of the elevation change beyond a 15% grade.

During the hike the app compares the time spent walking with the estimate for the distance covered. It starts adapting after at least 500 metres of progress and 10 minutes of **estimated** walking time. A long location gap, an implausible jump or significant backtracking resets the pace sample. The app falls back to the terrain estimate until it has enough new observations.

| Implementation | Terrain estimate | Pace adjustment |
| --- | --- | --- |
| Android | [HikingTime.kt](../apps/android/app/src/main/java/org/trailmesh/app/maps/HikingTime.kt) | [HikingPace.kt](../apps/android/app/src/main/java/org/trailmesh/app/maps/HikingPace.kt) |
| iPhone | [HikingTime.swift](../apps/ios/Sources/TrailMeshMaps/HikingTime.swift) | [HikingPace.swift](../apps/ios/Sources/TrailMeshMaps/HikingPace.swift) |

The selected renderer candidates are MapLibre Native Android 13.5.4 and iOS 7.0.0, which explicitly support local PMTiles files. Valhalla Mobile 0.6.6 supplies the on-device route engine, paired with graph data built by Valhalla 3.9.2. The iPhone product requires iOS 17.0 or later for the C++ runtime used by the route engine. These are implementation selections. Successful native rendering, routing, and physical-device acceptance require recorded tests. [Android PMTiles support](https://github.com/maplibre/maplibre-native/blob/android-v13.5.4/platform/android/docs/data/PMTiles.md), [iPhone PMTiles support](https://github.com/maplibre/maplibre-native/blob/ios-v7.0.0/platform/ios/MapLibre.docc/PMTiles.md), [Valhalla Mobile](https://github.com/Rallista/valhalla-mobile/tree/0.6.6)

A renderer is not a map-data license. Select a provider/package that explicitly permits the intended offline downloads and redistribution, preserve attribution, and record terms and limits. Do not bulk-download standard OpenStreetMap raster tiles for offline packs; that endpoint's policy prohibits such use. [OSM tile policy](https://operations.osmfoundation.org/policies/tiles/)

### 15.1 Region preparation

- Start with the permitted Rila hiking region. Derive map tiles, the routing graph, and named-place search from the same dated OpenStreetMap extract.
- Download tiles, local style, required icons and fonts, a compatible routing graph, a place index, and licenses. Every file has a declared length and SHA-256 hash.
- Show estimated size, zoom range, coverage, provider, and data date.
- Verify the trusted manifest hash before parsing and verify every file before publishing a complete immutable revision as “Ready offline.”
- Support pause/resume, failed download recovery, and explicit deletion.
- Test outside the downloaded extent and show a clear coverage boundary.
- Keep staging, installed map data, and renderer caches separate from signed-report storage. Recover partial downloads after interruption. Cancellation must prevent late publication.
- Keep active renderer and route-engine resources leased. Removal must wait or report busy while a graph is mapped or a renderer uses the pack.
- Resolve all style, tile, font, icon, and graph references to local files. A prepared map must not silently fetch missing resources from the internet.

The mountain map must be daylight-readable and visually coherent. Use clear trail strokes and label contrast, restrained vegetation and water colors, real shaded relief, named peaks and huts, and legible Cyrillic and Latin names. Include mapped minor footpaths, steps, and tracks as well as main hiking trails. Zoom-dependent drawing may reduce clutter, but must preserve minor paths at hiking zooms. OpenStreetMap can omit trails or contain outdated features, so complete real-world coverage cannot be promised. A displayed path does not establish accessibility, safety, markings, or suitability for a particular hiker.

Do not assume any MBTiles or PMTiles file can be opened by every renderer/version. If using packaged archives, prove compatibility in the mapping spike before committing to that format.

### 15.2 Routes

The user selects a start and destination by local place search or map coordinates. Compute the hiking route on the phone using the installed region graph. Return graph-derived geometry, distance, and estimated walking time. Distinguish missing data, outside coverage, a distant path snap, and no connected route. Never replace routing failure with a straight line presented as a walking route.

Use pedestrian routing with access, restriction, and construction checks enabled. Valhalla defaults to difficulty level 2, with an explicit selection from 0 through 6. The mapped Malyovitsa summit approach requires level 3 for the demonstration route. Missing difficulty tags do not establish easy or safe terrain. Routing uses dated map data and cannot establish current trail conditions.

Keep full route geometry locally for map display. The existing relevance contract permits at most 2048 E7 points. A longer route requires tested bounded-error simplification or an explicit route-too-complex result. Do not truncate or sparsely sample it, which would silently change report selection. Exact route geometry must not be transmitted during report encounters or diagnostic export.

A future GPX import can use the same route-selection boundary. Parse defensively with bounded file and point counts, external entities disabled, and validated coordinates. GPX import does not replace the required fully offline route calculation.

Local route relevance can use minimum distance to a simplified polyline, a selectable corridor width initially 1 km, and a spatial index. Direction-of-travel estimates are optional and uncertain. Do not automatically reroute users around hazards without a validated route engine and appropriate context.

Location is optional for manual report placement. GPS position can be available without internet, but acquisition and accuracy vary. Display accuracy and allow correction. Background location recording is not required for MVP.
