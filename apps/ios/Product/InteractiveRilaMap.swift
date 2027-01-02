import CoreLocation
import MapLibre
import UIKit
import SwiftUI
import TrailMeshMaps
import TrailMeshReports

enum ExploreCameraCommand {
    case overview
    case place(Place)
    case detail(Place)
    case location(MapPoint, abovePanel: Bool)
    case route([MapPoint])
    case fullscreen([MapPoint])
    case zoom(Double)
}

struct ExploreCameraRequest {
    let id = UUID()
    let command: ExploreCameraCommand
}

@MainActor
final class ExploreMapViewport {
    weak var map: MLNMapView?
    var previousCamera: MLNMapCamera?
    var previousRegion: URL?

    func contains(_ place: Place) -> Bool {
        guard let map else { return false }
        let coordinate = MapPoint(latE7: place.latE7, lonE7: place.lonE7).coordinate
        return map.bounds.contains(map.convert(coordinate, toPointTo: map))
    }
}

struct InteractiveRilaMap: UIViewRepresentable {
    @AppStorage("showTerrain") private var terrain = true
    @AppStorage("showPeaks") private var peaks = true
    @AppStorage("showReports") private var showReports = true
    let styleURL: URL
    let onCenter: (MapPoint) -> Void
    let initialSize: CGSize
    let resources: ExploreMapResources
    let viewport: ExploreMapViewport
    let cameraRequest: ExploreCameraRequest?
    let route: HikingRoute?
    let routeID: UUID?
    let sketch: [MapPoint]
    let stops: [MapPoint]
    let currentPosition: MapPoint?
    let reports: [StoredReport]
    let selectedReportID: String?
    let pickingReportLocation: Bool
    let pickCenterRequest: UUID?
    let selectedPlace: Place?
    let onPlaceVisibility: (String?) -> Void
    let onPlace: (Place) -> Void
    let onReport: (StoredReport) -> Void
    let onPickReportLocation: (MapPoint) -> Void
    let onLoaded: () -> Void
    let onFailure: () -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(resources: resources, onLoaded: onLoaded, onFailure: onFailure)
    }

    func makeUIView(context: Context) -> MLNMapView {
        OfflineHTTPBlocker.configureRenderer()
        let map = MLNMapView(frame: .zero, styleURL: styleURL)
        viewport.map = map
        map.delegate = context.coordinator
        let connected = styleURL == resources.onlineStyleURL
        map.minimumZoomLevel = connected ? 5 : 8
        map.maximumZoomLevel = Double(resources.region.manifest.maxZoom) + 2
        map.maximumScreenBounds = connected ? MLNCoordinateBounds(
            sw: CLLocationCoordinate2D(latitude: 40.8, longitude: 21.6),
            ne: CLLocationCoordinate2D(latitude: 44.7, longitude: 29.1)
        ) : regionBounds
        map.isPitchEnabled = false
        map.isRotateEnabled = false
        map.showsLogoView = false
        // Fit the valley between the heading and dock using the DEM's z12 projection.
        let widthScale = (Double(initialSize.width) - 132) / 355
        let heightScale = (Double(initialSize.height) - 240) / 714
        let scale = max(0.16, min(1, widthScale, heightScale))
        let mountain = MountainRegion.catalog.first { $0.id == resources.region.manifest.id } ?? .rila
        let trailArea = CLLocationCoordinate2D(latitude: mountain.latitude + 0.0001628 / scale, longitude: mountain.longitude)
        map.setCenter(trailArea, zoomLevel: 12 + log2(2400 * scale / 512), animated: false)
        if viewport.previousRegion == resources.styleURL, let camera = viewport.previousCamera {
            map.camera = camera
            context.coordinator.cameraRequestID = cameraRequest?.id
        }
        viewport.previousRegion = resources.styleURL
        context.coordinator.viewport = viewport
        context.coordinator.onCenter = onCenter
        map.showsAttributionButton = false
        let picker = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handleTap(_:)))
        picker.delegate = context.coordinator
        picker.cancelsTouchesInView = false
        for gesture in map.gestureRecognizers ?? [] {
            if let tap = gesture as? UITapGestureRecognizer, tap.numberOfTapsRequired > 1 { picker.require(toFail: tap) }
        }
        map.addGestureRecognizer(picker)
        return map
    }

    func updateUIView(_ map: MLNMapView, context: Context) {
        context.coordinator.updateRoute(route, id: routeID, on: map)
        context.coordinator.updateSketch(sketch, on: map)
        context.coordinator.updateStops(stops, on: map)
        context.coordinator.updatePosition(currentPosition, on: map)
        context.coordinator.updateReports(showReports ? reports : [], on: map)
        for id in resources.layerIDs(["mountain-relief", "malyovitsa-contours", "peaks", "peak-caption"]) {
            let enabled = id.hasPrefix("peak") ? peaks : terrain
            if let layer = map.style?.layer(withIdentifier: id), layer.isVisible != enabled {
                layer.isVisible = enabled
            }
        }
        for (id, enabled) in [("bg-mountain-relief", terrain), ("bg-peaks", peaks)] {
            if let layer = map.style?.layer(withIdentifier: id), layer.isVisible != enabled {
                layer.isVisible = enabled
            }
        }
        if selectedReportID == nil {
            context.coordinator.clearReportSelection(on: map)
        }
        context.coordinator.onReport = onReport
        context.coordinator.onPlaceVisibility = onPlaceVisibility
        context.coordinator.selectedPlace = selectedPlace
        context.coordinator.updatePlaceVisibility(on: map)
        context.coordinator.onPickReportLocation = onPickReportLocation
        context.coordinator.onPlace = onPlace
        context.coordinator.pickingReportLocation = pickingReportLocation
        if pickingReportLocation, let request = pickCenterRequest,
           context.coordinator.centerRequestID != request {
            context.coordinator.centerRequestID = request
            let center = CGPoint(x: map.bounds.midX, y: map.bounds.midY)
            if let point = MapPoint(coordinate: map.convert(center, toCoordinateFrom: map)) {
                DispatchQueue.main.async { onPickReportLocation(point) }
            }
        }
        guard let cameraRequest, context.coordinator.cameraRequestID != cameraRequest.id else { return }
        context.coordinator.cameraRequestID = cameraRequest.id
        switch cameraRequest.command {
        case .overview: showOverview(on: map)
        case .detail(let place):
            let target = CLLocationCoordinate2D(latitude: Double(place.latE7) / 1e7, longitude: Double(place.lonE7) / 1e7)
            let hut = place.kind == "hut"
            map.setCenter(target, zoomLevel: max(map.zoomLevel, hut ? 13.87 : 14.4), animated: false)
            let anchor = CGPoint(x: map.bounds.midX, y: map.bounds.height - (hut ? 162 : 204))
            map.setCenter(map.convert(anchor, toCoordinateFrom: map), animated: false)
        case .place(let place):
            map.setCenter(
                CLLocationCoordinate2D(latitude: Double(place.latE7) / 1e7, longitude: Double(place.lonE7) / 1e7),
                zoomLevel: max(map.zoomLevel, 13.5),
                animated: !UIAccessibility.isReduceMotionEnabled
            )
        case .location(let point, let abovePanel):
            guard resources.contains(point) || styleURL == resources.onlineStyleURL else { return }
            map.setCenter(point.coordinate, zoomLevel: max(map.zoomLevel, 14),
                          animated: !abovePanel && !UIAccessibility.isReduceMotionEnabled)
            if abovePanel {
                // Place the fix in the visible map between the top controls and the route panel.
                let anchor = CGPoint(x: map.bounds.midX, y: map.bounds.height * 0.71)
                map.setCenter(map.convert(anchor, toCoordinateFrom: map), animated: false)
            }
        case .route(let points), .fullscreen(let points):
            let bottom: CGFloat
            if case .fullscreen = cameraRequest.command { bottom = 115 }
            else { bottom = min(490, map.bounds.height * 0.56) }
            if let south = points.map(\.latE7).min(), let north = points.map(\.latE7).max(),
               let west = points.map(\.lonE7).min(), let east = points.map(\.lonE7).max(),
               south != north || west != east {
                map.setVisibleCoordinateBounds(
                    MLNCoordinateBounds(sw: MapPoint(latE7: south, lonE7: west).coordinate,
                                        ne: MapPoint(latE7: north, lonE7: east).coordinate),
                    edgePadding: UIEdgeInsets(top: 112, left: 40, bottom: bottom, right: 68),
                    animated: false, completionHandler: nil
                )
            }
        case .zoom(let step): map.zoomLevel += step
        }
    }

    private var regionBounds: MLNCoordinateBounds {
        let bounds = resources.extent.map { Double($0) / 1e7 }
        return MLNCoordinateBounds(
            sw: CLLocationCoordinate2D(latitude: bounds[1], longitude: bounds[0]),
            ne: CLLocationCoordinate2D(latitude: bounds[3], longitude: bounds[2])
        )
    }

    private func showOverview(on map: MLNMapView) {
        map.setVisibleCoordinateBounds(
            regionBounds,
            edgePadding: UIEdgeInsets(top: 24, left: 20, bottom: 24, right: 20),
            animated: false,
            completionHandler: nil
        )
    }

    static func dismantleUIView(_ map: MLNMapView, coordinator: Coordinator) {
        map.delegate = nil
    }

    final class Coordinator: NSObject, MLNMapViewDelegate, UIGestureRecognizerDelegate {
        // Retain the verified pack until MapLibre has released this renderer.
        private let resources: ExploreMapResources
        private let onLoaded: () -> Void
        private let onFailure: () -> Void
        var onCenter: ((MapPoint) -> Void)?
        func updateCenter(_ map: MLNMapView) {
            let center = map.centerCoordinate
            guard CLLocationCoordinate2DIsValid(center) else { return }
            let point = MapPoint(latE7: Int64((center.latitude * 100).rounded()) * 100_000,
                                 lonE7: Int64((center.longitude * 100).rounded()) * 100_000)
            DispatchQueue.main.async { [weak self] in self?.onCenter?(point) }
        }
        weak var viewport: ExploreMapViewport?
        var cameraRequestID: UUID?
        var centerRequestID: UUID?
        private var placeLayers: [(MLNSymbolStyleLayer, NSPredicate?)] = []
        private var renderedStops: [MapPoint] = []
        private var stopMarkers: [MLNPointAnnotation] = []

        func updateStops(_ stops: [MapPoint], on map: MLNMapView) {
            guard stops != renderedStops else { return }
            renderedStops = stops
            for marker in stopMarkers { map.removeAnnotation(marker) }
            stopMarkers = stops.enumerated().map { index, place in
                let pin = MLNPointAnnotation()
                pin.coordinate = place.coordinate
                pin.title = "Stop \(index + 1)"
                return pin
            }
            for marker in stopMarkers { map.addAnnotation(marker) }
        }

        private var renderedRouteID: UUID?
        private var drawn: [MapPoint] = []
        private var sketchSource: MLNShapeSource?

        func updateSketch(_ points: [MapPoint], on map: MLNMapView) {
            guard points != drawn else { return }
            drawn = points
            renderSketch()
        }

        private func renderSketch() {
            guard drawn.count > 1 else {
                sketchSource?.shape = nil
                return
            }
            var coordinates = drawn.map(\.coordinate)
            sketchSource?.shape = MLNPolyline(coordinates: &coordinates, count: UInt(coordinates.count))
        }

        private var line: MLNPolyline?
        private var routeStart: MLNPointAnnotation?
        private var routeFinish: MLNPointAnnotation?
        private var locationPoint: MapPoint?
        private var locationMarker: MLNPointAnnotation?
        private var reportMarkers: [String: MLNPointAnnotation] = [:]
        private var visibleReports: [ObjectIdentifier: StoredReport] = [:]
        private weak var selectedReportMarker: MLNPointAnnotation?
        var pickingReportLocation = false
        var onPlace: ((Place) -> Void)?
        var onReport: ((StoredReport) -> Void)?
        var selectedPlace: Place?
        var onPlaceVisibility: ((String?) -> Void)?
        private var lastVisiblePlaceID: String?
        var onPickReportLocation: ((MapPoint) -> Void)?

        init(resources: ExploreMapResources, onLoaded: @escaping () -> Void, onFailure: @escaping () -> Void) {
            self.resources = resources
            self.onLoaded = onLoaded
            self.onFailure = onFailure
        }

        func updateRoute(_ route: HikingRoute?, id: UUID?, on map: MLNMapView) {
            guard id != renderedRouteID else { return }
            renderedRouteID = id
            if let line { map.removeAnnotation(line) }
            line = nil
            if let routeStart { map.removeAnnotation(routeStart) }
            if let routeFinish { map.removeAnnotation(routeFinish) }
            routeStart = nil
            routeFinish = nil
            guard var coordinates = route?.points.map(\.coordinate), coordinates.count >= 2 else { return }
            let overlay = MLNPolyline(coordinates: &coordinates, count: UInt(coordinates.count))
            line = overlay
            map.addAnnotation(overlay)

            let start = MLNPointAnnotation()
            start.coordinate = coordinates[0]
            start.title = "Route start marker"
            routeStart = start
            let finish = MLNPointAnnotation()
            finish.coordinate = coordinates[coordinates.count - 1]
            finish.title = "Route destination marker"
            routeFinish = finish
            map.addAnnotation(start)
            map.addAnnotation(finish)
        }

        func updatePosition(_ point: MapPoint?, on map: MLNMapView) {
            guard point != locationPoint else { return }
            locationPoint = point
            if let locationMarker { map.removeAnnotation(locationMarker) }
            locationMarker = nil
            guard let point else { return }
            let marker = MLNPointAnnotation()
            marker.coordinate = point.coordinate
            marker.title = "My location"
            locationMarker = marker
            map.addAnnotation(marker)
        }

        func updateReports(_ reports: [StoredReport], on map: MLNMapView) {
            let ids = Set(reports.map(\.bundleID))
            for id in Array(reportMarkers.keys) where !ids.contains(id) {
                if let marker = reportMarkers.removeValue(forKey: id) {
                    visibleReports.removeValue(forKey: ObjectIdentifier(marker))
                    map.removeAnnotation(marker)
                }
            }
            for report in reports where reportMarkers[report.bundleID] == nil {
                let marker = MLNPointAnnotation()
                marker.coordinate = MapPoint(latE7: report.latitude, lonE7: report.longitude).coordinate
                marker.title = ReportCategory.title(for: report)
                reportMarkers[report.bundleID] = marker
                visibleReports[ObjectIdentifier(marker)] = report
                map.addAnnotation(marker)
            }
        }

        func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                               shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool {
            !pickingReportLocation && (other as? UITapGestureRecognizer)?.numberOfTapsRequired == 1
        }

        @objc func handleTap(_ recognizer: UITapGestureRecognizer) {
            guard let map = recognizer.view as? MLNMapView else { return }
            let pixel = recognizer.location(in: map)
            if pickingReportLocation {
                if let point = MapPoint(coordinate: map.convert(pixel, toCoordinateFrom: map)) {
                    onPickReportLocation?(point)
                }
                return
            }
            let box = CGRect(x: pixel.x - 20, y: pixel.y - 20, width: 40, height: 40)
            let hitsReport = reportMarkers.values.contains { marker in
                guard box.contains(map.convert(marker.coordinate, toPointTo: map)),
                      let report = visibleReports[ObjectIdentifier(marker)] else { return false }
                return ExploreReports.current(report)
            }
            guard !hitsReport else { return }

            let layers = Set(resources.layerIDs(["hut-caption", "peak-caption", "huts", "peaks", "settlements", "water-names"]))
            let features = map.visibleFeatures(at: pixel, styleLayerIdentifiers: layers)
                + map.visibleFeatures(in: box, styleLayerIdentifiers: layers)
            for case let feature as MLNPointFeature in features {
                guard let point = MapPoint(coordinate: feature.coordinate),
                      resources.contains(point),
                      let name = ["name:bg", "name:latin", "name:en", "name"].lazy
                        .compactMap({ feature.attribute(forKey: $0) as? String })
                        .first(where: { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }) else { continue }
                let coordinate = CLLocation(latitude: feature.coordinate.latitude, longitude: feature.coordinate.longitude)
                var nearest: Place?
                var nearestDistance: CLLocationDistance = 100
                for place in resources.places.matches(named: name) {
                    let latitude = Double(place.latE7) / 10_000_000
                    let longitude = Double(place.lonE7) / 10_000_000
                    let candidate = CLLocation(latitude: latitude, longitude: longitude)
                    let distance = coordinate.distance(from: candidate)
                    guard distance <= nearestDistance else { continue }
                    if nearest == nil || distance < nearestDistance {
                        nearest = place
                        nearestDistance = distance
                    }
                }
                onPlace?(nearest ?? Place(mapSymbol: name, at: point))
                break
            }
        }

        func mapView(_ mapView: MLNMapView, didSelect annotation: any MLNAnnotation) {
            guard let point = annotation as? MLNPointAnnotation,
                  !pickingReportLocation,
                  let report = visibleReports[ObjectIdentifier(point)], ExploreReports.current(report) else { return }
            selectedReportMarker = point
            DispatchQueue.main.async { [weak self] in self?.onReport?(report) }
        }

        func clearReportSelection(on map: MLNMapView) {
            guard let selectedReportMarker else { return }
            map.deselectAnnotation(selectedReportMarker, animated: false)
            self.selectedReportMarker = nil
        }

        func mapView(_ mapView: MLNMapView, regionDidChangeAnimated animated: Bool) {
            viewport?.previousCamera = mapView.camera
            updateCenter(mapView)
            updatePlaceVisibility(on: mapView)
            fitPlaceLabels(on: mapView)
        }

        private func fitPlaceLabels(on map: MLNMapView) {
            let frame = map.bounds.inset(by: UIEdgeInsets(
                top: min(105, map.bounds.height * 0.2), left: 20,
                bottom: min(190, map.bounds.height * 0.32), right: 20
            ))
            guard !frame.isEmpty, !placeLayers.isEmpty else { return }
            let corners = [
                CGPoint(x: frame.minX, y: frame.minY), CGPoint(x: frame.maxX, y: frame.minY),
                CGPoint(x: frame.maxX, y: frame.maxY), CGPoint(x: frame.minX, y: frame.maxY),
                CGPoint(x: frame.minX, y: frame.minY)
            ]
            var points = corners.map { map.convert($0, toCoordinateFrom: map) }
            let polygon = MLNPolygon(coordinates: &points, count: UInt(points.count))
            let inside = NSPredicate(format: "SELF IN %@", polygon)
            for (layer, original) in placeLayers {
                layer.predicate = NSCompoundPredicate(andPredicateWithSubpredicates: [original, inside].compactMap { $0 })
            }
        }

        func updatePlaceVisibility(on map: MLNMapView) {
            let visibleID = selectedPlace.flatMap { place -> String? in
                let coordinate = MapPoint(latE7: place.latE7, lonE7: place.lonE7).coordinate
                let point = map.convert(coordinate, toPointTo: map)
                return map.bounds.contains(point) ? place.id : nil
            }
            guard visibleID != lastVisiblePlaceID else { return }
            lastVisiblePlaceID = visibleID
            DispatchQueue.main.async { [weak self] in
                guard let self, self.lastVisiblePlaceID == visibleID else { return }
                self.onPlaceVisibility?(visibleID)
            }
        }

        func mapView(_ mapView: MLNMapView, strokeColorForShapeAnnotation annotation: MLNShape) -> UIColor {
            return UIColor(red: 22 / 255, green: 78 / 255, blue: 199 / 255, alpha: 1)
        }

        func mapView(_ mapView: MLNMapView, lineWidthForPolylineAnnotation annotation: MLNPolyline) -> CGFloat {
            5
        }

        func mapView(_ mapView: MLNMapView, imageFor annotation: any MLNAnnotation) -> MLNAnnotationImage? {
            guard let point = annotation as? MLNPointAnnotation else { return nil }
            if let index = stopMarkers.firstIndex(where: { $0 === point }) {
                let key = "stop-\(index)"
                if let marker = mapView.dequeueReusableAnnotationImage(withIdentifier: key) { return marker }
                let image = UIGraphicsImageRenderer(size: CGSize(width: 32, height: 32)).image { context in
                    let rect = CGRect(x: 0, y: 0, width: 32, height: 32)
                    UIColor.white.setFill()
                    context.cgContext.fillEllipse(in: rect)
                    UIColor(red: 22 / 255, green: 78 / 255, blue: 199 / 255, alpha: 1).setFill()
                    context.cgContext.fillEllipse(in: rect.insetBy(dx: 2, dy: 2))
                    let number = NSAttributedString(string: String(index + 1), attributes: [
                        .font: UIFont.boldSystemFont(ofSize: 15), .foregroundColor: UIColor.white
                    ])
                    number.draw(at: CGPoint(x: 16 - number.size().width / 2, y: 16 - number.size().height / 2))
                }
                return MLNAnnotationImage(image: image, reuseIdentifier: key)
            }
            if point === routeStart || point === routeFinish {
                let start = point === routeStart
                let identifier = start ? "route-start" : "route-finish"
                if let marker = mapView.dequeueReusableAnnotationImage(withIdentifier: identifier) { return marker }
                let image = UIGraphicsImageRenderer(size: CGSize(width: 18, height: 18)).image { context in
                    let blue = UIColor(red: 22 / 255, green: 78 / 255, blue: 199 / 255, alpha: 1)
                    let bounds = CGRect(x: 0, y: 0, width: 18, height: 18)
                    context.cgContext.setFillColor((start ? blue : UIColor.white).cgColor)
                    context.cgContext.fillEllipse(in: bounds)
                    context.cgContext.setFillColor((start ? UIColor.white : blue).cgColor)
                    context.cgContext.fillEllipse(in: bounds.insetBy(dx: 4, dy: 4))
                }
                return MLNAnnotationImage(image: image, reuseIdentifier: identifier)
            }
            let isLocation = point === locationMarker
            guard isLocation || visibleReports[ObjectIdentifier(point)] != nil else { return nil }
            let reuseID = isLocation ? "user-position" : "trail-report"
            if let image = mapView.dequeueReusableAnnotationImage(withIdentifier: reuseID) { return image }
            let image = UIGraphicsImageRenderer(size: CGSize(width: 24, height: 24)).image { context in
                let canvas = context.cgContext
                canvas.setFillColor(UIColor.white.cgColor)
                canvas.fillEllipse(in: CGRect(x: 0, y: 0, width: 24, height: 24))
                let orange = UIColor(red: 151 / 255, green: 68 / 255, blue: 11 / 255, alpha: 1)
                canvas.setFillColor((isLocation ? UIColor.systemBlue : orange).cgColor)
                let inset: CGFloat = isLocation ? 4 : 2
                canvas.fillEllipse(in: CGRect(x: 0, y: 0, width: 24, height: 24).insetBy(dx: inset, dy: inset))
                if !isLocation {
                    let mark = UIImage(systemName: "exclamationmark",
                                       withConfiguration: UIImage.SymbolConfiguration(pointSize: 13, weight: .bold))
                    mark?.withTintColor(.white, renderingMode: .alwaysOriginal)
                        .draw(in: CGRect(x: 10, y: 5, width: 4, height: 14))
                }
            }
            return MLNAnnotationImage(image: image, reuseIdentifier: reuseID)
        }

        func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
            let source = MLNShapeSource(identifier: "drawn-path", shape: nil, options: nil)
            style.addSource(source)
            let path = MLNLineStyleLayer(identifier: "drawn-path", source: source)
            path.lineColor = NSExpression(forConstantValue: UIColor.systemOrange)
            path.lineWidth = NSExpression(forConstantValue: 4)
            path.lineDashPattern = NSExpression(forConstantValue: [2, 1.5])
            style.addLayer(path)
            sketchSource = source
            renderSketch()
            placeLayers = resources.layerIDs(["huts", "peaks", "hut-caption", "peak-caption"]).compactMap { id in
                guard let layer = style.layer(withIdentifier: id) as? MLNSymbolStyleLayer else { return nil }
                return (layer, layer.predicate)
            }
            fitPlaceLabels(on: mapView)
            let manifest = resources.region.manifest
            if manifest.id == RilaRegion.id, manifest.revision == RilaRegion.revision,
               let base = style.layer(withIdentifier: "mountain-relief"),
               let bytes = NSDataAsset(name: "MalyovitsaRelief")?.data,
               let image = UIImage(data: bytes) {
                // A 1.5-tile square at z12 in the Rila elevation pack.
                let bounds = MLNCoordinateQuad(
                    topLeft: CLLocationCoordinate2D(latitude: 42.228828919, longitude: 23.304082031),
                    bottomLeft: CLLocationCoordinate2D(latitude: 42.131133346, longitude: 23.304082031),
                    bottomRight: CLLocationCoordinate2D(latitude: 42.131133346, longitude: 23.435917969),
                    topRight: CLLocationCoordinate2D(latitude: 42.228828919, longitude: 23.435917969)
                )
                let source = MLNImageSource(identifier: "malyovitsa-relief", coordinateQuad: bounds, image: image)
                style.addSource(source)
                let layer = MLNRasterStyleLayer(identifier: "malyovitsa-contours", source: source)
                style.insertLayer(layer, above: base)
            }
            let configuration = UIImage.SymbolConfiguration(pointSize: 13, weight: .semibold)
            style.setImage(mapCaption("Malyovitsa Hut", height: "1,976 m", right: true), forName: "hut-caption")
            style.setImage(mapCaption("Malyovitsa Peak", height: "2,729 m"), forName: "peak-caption")
            style.setImage(mapCaption("Elenino Lake"), forName: "lake-caption")
            for (name, symbol) in [("trailmesh-hut", "house.fill"), ("trailmesh-peak", "mountain.2.fill")] {
                if let icon = UIImage(systemName: symbol, withConfiguration: configuration) {
                    style.setImage(icon.withTintColor(.black, renderingMode: .alwaysOriginal), forName: name)
                }
            }
        }

        private func mapCaption(_ name: String, height: String? = nil, right: Bool = false) -> UIImage {
            let lake = height == nil
            let ink = UIColor(red: 0.06, green: 0.16, blue: 0.23, alpha: 1)
            let water = UIColor(red: 0.16, green: 0.41, blue: 0.51, alpha: 1)
            let serif = UIFont(name: "Georgia-Italic", size: 15) ?? .italicSystemFont(ofSize: 15)
            let title = NSAttributedString(string: name, attributes: [
                .font: lake ? serif : UIFont.systemFont(ofSize: 14, weight: .semibold),
                .foregroundColor: lake ? water : ink
            ])
            let size = CGSize(width: ceil(title.size().width) + 6, height: lake ? 22 : 36)
            return UIGraphicsImageRenderer(size: size).image { context in
                context.cgContext.setShadow(offset: .zero, blur: 2, color: UIColor.white.cgColor)
                title.draw(at: CGPoint(x: 3, y: 2))
                if let height {
                    let altitude = NSAttributedString(string: height, attributes: [
                        .font: UIFont.systemFont(ofSize: 12, weight: .medium), .foregroundColor: ink
                    ])
                    altitude.draw(at: CGPoint(x: right ? size.width - altitude.size().width - 3 : 3, y: 19))
                }
            }
        }

        func mapViewDidFinishLoadingMap(_ mapView: MLNMapView) {
            updateCenter(mapView)
            updatePlaceVisibility(on: mapView)
            DispatchQueue.main.async { self.onLoaded() }
        }

        func mapViewDidFailLoadingMap(_ mapView: MLNMapView, withError error: Error) {
            DispatchQueue.main.async { self.onFailure() }
        }
    }
}
