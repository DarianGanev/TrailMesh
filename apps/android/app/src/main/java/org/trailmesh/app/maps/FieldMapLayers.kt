package org.trailmesh.app.maps

import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.expressions.Expression
import org.maplibre.geojson.Polygon
import org.trailmesh.app.R
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.trailmesh.app.persistence.StoredReport
import kotlin.math.roundToLong

internal fun LatLng.mapPoint() = MapPoint(
    (latitude * 1e7).roundToLong(),
    (longitude * 1e7).roundToLong(),
)

internal fun MapPoint.latLng() = LatLng(latE7 / 1e7, lonE7 / 1e7)
private fun MapPoint.geometry() = Point.fromLngLat(lonE7 / 1e7, latE7 / 1e7)

internal class FieldMapLayers(style: Style) {
    private val gap = GeoJsonSource("field-gap")
    private val sketch = GeoJsonSource("field-sketch")
    private val route = GeoJsonSource("field-route")
    private val start = GeoJsonSource("field-route-start")
    private val finish = GeoJsonSource("field-route-finish")
    private val reports = GeoJsonSource("field-reports")
    private val selected = GeoJsonSource("field-report-selection")
    private val location = GeoJsonSource("field-location")

    private val placeLayers = style.layers.filterIsInstance<SymbolLayer>()
        .filter { it.id.substringBefore(":") in setOf("huts", "peaks", "hut-caption", "peak-caption") }
        .map { it to it.filter }

    // Only show place pins in the usable part of the map. Reports remain visible everywhere.
    fun fitPlaceLabels(map: MapLibreMap, width: Int, height: Int, density: Float) {
        val left = 20 * density
        val right = width - left
        val top = minOf(105 * density, height * .2f)
        val bottom = height - minOf(190 * density, height * .32f)
        if (right <= left || bottom <= top) return
        fun point(x: Float, y: Float): Point {
            val coordinate = map.projection.fromScreenLocation(PointF(x, y))
            return Point.fromLngLat(coordinate.longitude, coordinate.latitude)
        }
        val ring = listOf(point(left, top), point(right, top), point(right, bottom), point(left, bottom), point(left, top))
        val inside = Expression.within(Polygon.fromLngLats(listOf(ring)))
        placeLayers.forEach { (layer, filter) ->
            layer.setFilter(if (filter == null) inside else Expression.all(filter, inside))
        }
    }

    init {
        // The contour raster covers a 1.5-tile square at z12 in the installed Rila DEM.
        if (style.getLayer("mountain-relief") != null) {
            val bounds = LatLngQuad(
                LatLng(42.228828919, 23.304082031), LatLng(42.228828919, 23.435917969),
                LatLng(42.131133346, 23.435917969), LatLng(42.131133346, 23.304082031),
            )
            val source = ImageSource("malyovitsa-relief", bounds, R.drawable.malyovitsa_relief)
            style.addSource(source)
            style.addLayerAbove(RasterLayer("malyovitsa-contours", source.id), "mountain-relief")
        }
        listOf(gap, sketch, route, start, finish, reports, selected, location).forEach(style::addSource)
        style.addLayer(CircleLayer("field-gap-pin", gap.id).withProperties(
            circleRadius(5f), circleColor(Color.rgb(185, 78, 14)), circleStrokeWidth(2f), circleStrokeColor(Color.WHITE),
        ))
        style.addLayer(LineLayer("field-sketch-line", sketch.id).withProperties(
            lineColor(Color.rgb(185, 78, 14)), lineWidth(4f), lineDasharray(arrayOf(2f, 1.5f)),
        ))
        style.addLayer(LineLayer("field-route-edge", route.id).withProperties(
            lineColor(Color.WHITE), lineWidth(7f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        ))
        style.addLayer(LineLayer("field-route-line", route.id).withProperties(
            lineColor(Color.rgb(22, 78, 199)), lineWidth(4f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        ))
        val blue = Color.rgb(22, 78, 199)
        style.addLayer(CircleLayer("field-route-origin", start.id).withProperties(
            circleColor(Color.WHITE), circleRadius(5f), circleStrokeColor(blue), circleStrokeWidth(4f),
        ))
        style.addLayer(CircleLayer("field-route-destination", finish.id).withProperties(
            circleColor(blue), circleRadius(5f), circleStrokeColor(Color.WHITE), circleStrokeWidth(4f),
        ))
        style.addLayer(CircleLayer(REPORT_LAYER, reports.id).withProperties(
            circleColor(Color.rgb(151, 68, 11)), circleRadius(10f), circleStrokeColor(Color.WHITE), circleStrokeWidth(2f),
        ))
        style.addLayer(SymbolLayer("report-mark", reports.id).withProperties(
            textField("!"), textFont(arrayOf("Noto Sans Regular")), textSize(15f),
            textColor(Color.WHITE), textAllowOverlap(true), textIgnorePlacement(true),
        ))
        style.addLayer(CircleLayer("field-report-selection-ring", selected.id).withProperties(
            circleColor(Color.TRANSPARENT), circleRadius(12f), circleStrokeColor(Color.rgb(22, 75, 86)),
            circleStrokeWidth(2f),
        ))
        style.addLayer(CircleLayer("field-location-dot", location.id).withProperties(
            circleColor(Color.rgb(28, 101, 201)), circleRadius(8f), circleStrokeColor(Color.WHITE), circleStrokeWidth(2f),
        ))
    }

    fun showSketch(points: List<MapPoint>) {
        if (points.size < 2) sketch.setGeoJson(emptyFeatures())
        else sketch.setGeoJson(LineString.fromLngLats(points.map { it.geometry() }))
        if (points.isEmpty()) start.setGeoJson(emptyFeatures())
        else start.setGeoJson(points.first().geometry())
        if (points.size < 2) finish.setGeoJson(emptyFeatures())
        else finish.setGeoJson(points.last().geometry())
    }

    fun showGap(mapped: MapPoint?, pin: MapPoint?) {
        if (mapped == null || pin == null) {
            sketch.setGeoJson(emptyFeatures())
            gap.setGeoJson(emptyFeatures())
        } else {
            sketch.setGeoJson(LineString.fromLngLats(listOf(mapped.geometry(), pin.geometry())))
            gap.setGeoJson(pin.geometry())
        }
    }

    fun showRoute(geometry: HikingRoute?) {
        val points = geometry?.points.orEmpty()
        if (points.size < 2) {
            for (source in listOf(route, start, finish)) source.setGeoJson(emptyFeatures())
            return
        }
        route.setGeoJson(LineString.fromLngLats(points.map { it.geometry() }))
        start.setGeoJson(points.first().geometry())
        finish.setGeoJson(points.last().geometry())
    }

    fun showReports(rows: List<StoredReport>) = reports.setGeoJson(FeatureCollection.fromFeatures(
        rows.map { report ->
            Feature.fromGeometry(MapPoint(report.latE7, report.lonE7).geometry()).apply {
                addStringProperty("report", report.bundleID)
            }
        },
    ))

    fun selectReport(point: MapPoint?) = selected.setGeoJson(
        if (point == null) emptyFeatures() else FeatureCollection.fromFeature(Feature.fromGeometry(point.geometry())),
    )

    fun showLocation(point: MapPoint?) = location.setGeoJson(
        if (point == null) emptyFeatures() else FeatureCollection.fromFeature(Feature.fromGeometry(point.geometry())),
    )

    private fun emptyFeatures() = FeatureCollection.fromFeatures(emptyList<Feature>())

    companion object {
        private const val REPORT_LAYER = "field-report-points"

        fun tappedPlace(
            map: MapLibreMap,
            coordinate: LatLng,
            tolerance: Float,
            coverage: Map<String, BoundsE7>,
        ): MountainPlace? {
            val pixel = map.projection.toScreenLocation(coordinate)
            val box = RectF(pixel.x - tolerance, pixel.y - tolerance, pixel.x + tolerance, pixel.y + tolerance)
            val layers = listOf("huts" to "hut", "peaks" to "peak", "hut-caption" to "hut", "peak-caption" to "peak", "settlements" to "place", "water-names" to "water")
            val targets = layers.flatMap { (id, kind) ->
                listOf(id to kind) + coverage.keys.drop(1).map { "$id:$it" to kind }
            }
            return targets.firstNotNullOfOrNull { (layer, kind) ->
                (map.queryRenderedFeatures(pixel, layer) + map.queryRenderedFeatures(box, layer))
                    .firstNotNullOfOrNull feature@{ feature ->
                        val geometry = feature.geometry() as? Point ?: return@feature null
                        val point = LatLng(geometry.latitude(), geometry.longitude()).mapPoint()
                        if (coverage.values.none { it.contains(point) }) return@feature null
                        val name = sequenceOf("name:bg", "name:latin", "name:en", "name")
                            .mapNotNull(feature::getStringProperty).firstOrNull { it.isNotBlank() }
                            ?: return@feature null
                        val placeKind = if (kind == "hut" && feature.getStringProperty("subclass") == "shelter")
                            "shelter" else kind
                        MountainPlace("map:${point.latE7}:${point.lonE7}", name, emptyList(), placeKind, point)
                    }
            }
        }

        fun tappedReports(map: MapLibreMap, coordinate: LatLng, tolerance: Float): Set<String> {
            val pixel = map.projection.toScreenLocation(coordinate)
            val box = RectF(pixel.x-tolerance, pixel.y-tolerance, pixel.x+tolerance, pixel.y+tolerance)
            return map.queryRenderedFeatures(box, REPORT_LAYER).mapNotNull {
                it.getStringProperty("report")
            }.toSet()
        }
    }
}
