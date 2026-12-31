import CoreLocation
import Observation
import SwiftUI
import TrailMeshMaps

extension MapPoint {
    init?(coordinate: CLLocationCoordinate2D) {
        guard CLLocationCoordinate2DIsValid(coordinate) else { return nil }
        self.init(latE7: Int64((coordinate.latitude * 1e7).rounded()), lonE7: Int64((coordinate.longitude * 1e7).rounded()))
    }

    var coordinate: CLLocationCoordinate2D {
        CLLocationCoordinate2D(latitude: Double(latE7) / 1e7, longitude: Double(lonE7) / 1e7)
    }
}

@MainActor
@Observable
final class ExploreLocation: NSObject, @preconcurrency CLLocationManagerDelegate {
    enum Issue: Equatable { case denied, unavailable }
    enum FixOwner: Equatable, Sendable { case map, planner, composer }

    // Core Location uses the run loop of the main-actor creation thread for its delegate.
    private let manager = CLLocationManager()
    private var foreground = true
    private var following = false
    private var requester: FixOwner?
    @ObservationIgnored private var deadline: Task<Void, Never>?
    private(set) var fix: CLLocation?
    private(set) var issue: Issue?
    private(set) var authorization: CLAuthorizationStatus = .notDetermined

    override init() {
        super.init()
        authorization = manager.authorizationStatus
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.activityType = .fitness
        manager.pausesLocationUpdatesAutomatically = false
        manager.distanceFilter = 5
    }

    func requestFix(for owner: FixOwner) {
        deadline?.cancel()
        requester = owner
        issue = nil
        deadline = Task { [weak self] in
            do { try await Task.sleep(for: .seconds(15)) }
            catch { return }
            guard let self, self.requester == owner else { return }
            self.cancelFix(for: owner)
            self.issue = .unavailable
        }
        updateRequest()
    }

    func follow(_ value: Bool) {
        guard value != following else { return }
        following = value
        if value { issue = nil }
        else { manager.stopUpdatingLocation() }
        updateRequest()
    }

    func setForeground(_ value: Bool) {
        guard foreground != value else { return }
        foreground = value
        if value { updateRequest() }
        else { manager.stopUpdatingLocation() }
    }

    func cancelFix(for owner: FixOwner) {
        guard requester == owner else { return }
        finishFix()
        if !following { manager.stopUpdatingLocation() }
    }

    private func finishFix() {
        requester = nil
        deadline?.cancel()
        deadline = nil
    }

    var recentFix: CLLocation? {
        guard let fix, abs(fix.timestamp.timeIntervalSinceNow) <= 30,
              (0...100).contains(fix.horizontalAccuracy) else { return nil }
        return fix
    }

    private func updateRequest() {
        guard foreground, following || requester != nil else { return }
        switch manager.authorizationStatus {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .authorizedWhenInUse, .authorizedAlways:
            if following { manager.startUpdatingLocation() }
            else { manager.requestLocation() }
        case .denied, .restricted:
            issue = .denied
            fix = nil
            finishFix()
        @unknown default:
            issue = .unavailable
            finishFix()
        }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        authorization = manager.authorizationStatus
        updateRequest()
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard foreground, let latest = locations.last, following || requester != nil else { return }
        fix = latest
        if recentFix != nil {
            issue = nil
            finishFix()
        }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        guard foreground, following || requester != nil else { return }
        let denied = (error as? CLError)?.code == .denied
        if following, !denied { return }
        finishFix()
        fix = nil
        issue = denied ? .denied : .unavailable
    }
}

@MainActor
@Observable
final class ExploreRoute {
    private(set) var result: HikingRoute?
    private(set) var destination = ""
    private(set) var navigating = false
    private(set) var error: String?
    private(set) var geometryID: UUID?
    private(set) var maximumTrailGrade = 2
    private(set) var turnInstruction: String?
    var remainingKm: Double? {
        guard let lastMatch, let result else { return nil }
        return max(0, result.distanceKm - lastMatch.match.distanceAlong / 1000)
    }
    private(set) var remainingSeconds: Double?
    private var pace = HikingPace()
    private var lastMatch: (fixAt: Date, match: HikingRoute.Progress)?
    private var requestID: UUID?

    private func connectedRoute(_ resources: ExploreMapResources, from: MapPoint, to: MapPoint,
                                grade: Int, request: UUID) async throws -> HikingRoute {
        let links = Dictionary(uniqueKeysWithValues: MountainRegion.catalog.map { ($0.id, $0.rilaCrossings) })
        let options = try RegionalLeg.options(maps: resources.maps.map(\.manifest), crossings: links, from: from, to: to)
        var routers = [String: OfflineHikingRouter]()
        var best: HikingRoute?
        var failure: Error = MapFailure.noRoute
        for option in options {
            var legs: [HikingRoute] = []
            do {
                for leg in option {
                    guard !Task.isCancelled, requestID == request else { throw CancellationError() }
                    let router: OfflineHikingRouter
                    if let existing = routers[leg.id] {
                        router = existing
                    } else {
                        guard let region = resources.maps.first(where: { $0.manifest.id == leg.id }) else {
                            throw MapFailure.outsideCoverage
                        }
                        let lease = try await resources.routingLease(for: region)
                        router = OfflineHikingRouter()
                        try await router.open(region, lease: lease)
                        routers[leg.id] = router
                    }
                    legs.append(try await router.route(from: leg.from, to: leg.to, maximumHikingDifficulty: grade))
                }
                guard let combined = HikingRoute.joined(legs) else { continue }
                if combined.timeSeconds < (best?.timeSeconds ?? .infinity) { best = combined }
                if option.count == 1 { break }
            } catch {
                failure = error
                if error is CancellationError { break }
            }
        }
        for router in routers.values { await router.close() }
        guard let best else { throw failure }
        return best
    }

    func calculate(resources: ExploreMapResources, from: MapPoint, to: MapPoint,
                   destination: String, grade: Int, stops: [MapPoint]) async -> Bool {
        let id = UUID()
        requestID = id
        error = nil

        do {
            try Task.checkCancellation()
            let points = [from] + stops + [to]
            var legs: [HikingRoute] = []
            for (start, end) in zip(points, points.dropFirst()) {
                guard start != end else { throw MapFailure.noRoute }
                let leg = try await connectedRoute(resources, from: start, to: end, grade: grade, request: id)
                legs.append(leg)
            }
            guard let route = HikingRoute.joined(legs) else { throw MapFailure.noRoute }
            try Task.checkCancellation()
            guard requestID == id else { return false }
            resetProgress()
            result = route
            geometryID = id
            self.destination = destination
            maximumTrailGrade = grade
            return true
        } catch {
            guard requestID == id, !Task.isCancelled else { return false }
            switch error {
            case MapFailure.outsideCoverage: self.error = "Download the maps for both places, including Rila between Pirin and Vitosha."
            case MapFailure.noRoute: self.error = "No route at grade \(grade). Check the endpoints and trail grade."
            default: self.error = "The route couldn’t be calculated. Try again."
            }
            return false
        }
    }

    func start(using fix: CLLocation?) {
        guard result != nil else { return }
        resetProgress()
        navigating = true
        updateGuidance(using: fix)
    }

    func clear() {
        requestID = nil
        geometryID = nil
        result = nil
        error = nil
        stop()
    }

    func stop() {
        navigating = false
        turnInstruction = nil
        resetProgress()
    }

    func resetProgress() {
        pace = HikingPace()
        remainingSeconds = nil
        lastMatch = nil
    }

    func updateGuidance(using fix: CLLocation?) {
        guard navigating, let result else { return }
        guard let fix, (0...60).contains(fix.horizontalAccuracy),
              let point = MapPoint(coordinate: fix.coordinate) else {
            resetProgress()
            turnInstruction = "Waiting for GPS. Follow the highlighted trail."
            return
        }
        let age = lastMatch.map { fix.timestamp.timeIntervalSince($0.fixAt) } ?? -1
        let previous = age >= 0 ? lastMatch?.match : nil
        let threshold = max(30, fix.horizontalAccuracy)
        guard let match = result.match(point, following: previous, useMovement: age <= 30,
                                       offRouteThreshold: threshold), match.offset <= threshold else {
            resetProgress()
            turnInstruction = "You’re away from the planned trail. Check the map."
            return
        }
        lastMatch = (fix.timestamp, match)
        if let remainingKm {
            remainingSeconds = pace.estimate(time: fix.timestamp.timeIntervalSinceReferenceDate,
                                             kmLeft: remainingKm,
                                             secondsLeft: result.remainingSeconds(km: remainingKm))
        }
        if result.isAtDestination(match, tolerance: max(12, fix.horizontalAccuracy)) {
            turnInstruction = "You’re near \(destination)"
        } else {
            turnInstruction = result.nextInstruction(at: match) ?? "Follow the trail shown on the map"
        }
    }
}

@MainActor
struct ExploreRoutePlanner: View {
    let resources: ExploreMapResources
    let editing: Bool
    let route: ExploreRoute
    let location: ExploreLocation
    let showRoute: (Place?, [Place], Place) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var start: Place?
    @State private var destination: Place?
    @State private var stops: [Place]
    @State private var showingGrade = false
    @State private var managingStops = false
    @State private var opened = false
    private let reopen: Bool
    private let markStops: ([Place], [MapPoint]) -> Void
    @State private var selecting: Endpoint?
    @State private var request: Task<Void, Never>?
    @State private var grade: Int
    @State private var calculationError: String?

    init(resources: ExploreMapResources, initialStart: Place?, initialStops: [Place], initialDestination: Place?, initialGrade: Int? = nil, editing: Bool,
         route: ExploreRoute, location: ExploreLocation, reopen: Bool, markStops: @escaping ([Place], [MapPoint]) -> Void,
         showRoute: @escaping (Place?, [Place], Place) -> Void) {
        self.resources = resources
        self.editing = editing
        self.route = route
        self.location = location
        self.reopen = reopen
        self.markStops = markStops
        self.showRoute = showRoute
        _start = State(initialValue: initialStart)
        _stops = State(initialValue: initialStops)
        _destination = State(initialValue: initialDestination)
        _grade = State(initialValue: initialGrade ?? route.maximumTrailGrade)
    }

    enum Endpoint: Hashable, Identifiable {
        case start, destination, stop(Int)
        var id: Self { self }
    }

    var body: some View {
        AtlasSheet(title: editing ? "Edit route" : "Plan a hike", back: backToPreview, largeTitle: true) {
            endpoints
            if destination != nil {
                Button { selecting = .stop(stops.count) } label: {
                    Label("Add stop", systemImage: "plus").font(.callout.bold()).frame(minHeight: 44)
                }
                .disabled(calculating)
            }
            Button { showingGrade.toggle() } label: {
                HStack(spacing: 10) {
                    Image(systemName: "mountain.2").foregroundStyle(AtlasStyle.accent)
                    VStack(alignment: .leading, spacing: 3) {
                        Text("Maximum trail grade").font(.callout.bold())
                        Text(gradeDescription).font(.subheadline).foregroundStyle(AtlasStyle.muted)
                    }
                    Spacer()
                    Image(systemName: showingGrade ? "chevron.up" : "chevron.down")
                        .font(.caption).foregroundStyle(AtlasStyle.accent)
                }
                .frame(minHeight: 54).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Maximum trail grade")
            .accessibilityValue(gradeDescription)
            .disabled(calculating)
            if showingGrade { gradePicker }
            if start == nil, let issue = location.issue, location.recentFix == nil {
                Text(issue == .denied ? "Location access is off. Choose a starting place or enable access in Settings." : "Location isn’t precise enough. Try again or choose a place.")
                    .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            }
            if sameEndpoint {
                Text("Choose different places for consecutive stops.").foregroundStyle(AtlasStyle.muted)
            } else if let calculationError {
                Text(calculationError).foregroundStyle(AtlasStyle.muted)
            }
        } footer: {
            AtlasFooter {
                if calculating {
                    ProgressView("Finding a trail…").frame(maxWidth: .infinity, minHeight: 48)
                } else if destination != nil, start == nil, location.recentFix == nil {
                    Button { location.requestFix(for: .planner) } label: {
                        Label("Get current location", systemImage: "location")
                    }
                    .buttonStyle(AtlasActionStyle())
                } else {
                    Button(action: calculate) {
                        Label(editing ? "Show preview" : "Preview route", systemImage: "point.topleft.down.to.point.bottomright.curvepath")
                    }
                    .buttonStyle(AtlasActionStyle())
                    .disabled(sameEndpoint || destination == nil)
                }
            }
        }
        .onAppear {
            guard !opened else { return }
            opened = true
            refreshMarkers()
            if reopen, start != nil || location.recentFix != nil { calculate() }
        }
        .onChange(of: itinerary.map(\.id)) { _, _ in
            calculationError = nil
            refreshMarkers()
        }
        .sheet(item: Binding(get: { managingStops ? nil : selecting }, set: { selecting = $0 })) { endpoint in
            placePicker(for: endpoint)
        }
        .onChange(of: grade) { _, _ in calculationError = nil }
        .onDisappear {
            request?.cancel()
            location.cancelFix(for: .planner)
        }
    }

    private var itinerary: [Place] {
        [start].compactMap { $0 } + stops + [destination].compactMap { $0 }
    }

    private func refreshMarkers() {
        let points = itinerary.map { MapPoint(latE7: $0.latE7, lonE7: $0.lonE7) }
        markStops(stops, points)
    }

    private var calculating: Bool { request != nil }

    private var backToPreview: (() -> Void)? {
        guard editing else { return nil }
        return { dismiss() }
    }

    private var endpoints: some View {
        HStack(spacing: 8) {
            VStack(spacing: 0) {
                endpointButton("Start", place: start, fallback: "Current location") {
                    selecting = .start
                }
                AtlasDivider().padding(.leading, 34)
                if !stops.isEmpty {
                    Button { managingStops = true } label: {
                        HStack(spacing: 10) {
                            Image(systemName: "point.topleft.down.to.point.bottomright.curvepath")
                                .foregroundStyle(AtlasStyle.accent)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(stops.count == 1 ? "1 stop" : "\(stops.count) stops").font(.callout.bold())
                                Text(stops.map(\.displayName).joined(separator: " · "))
                                    .lineLimit(1).font(.subheadline).foregroundStyle(AtlasStyle.muted)
                            }
                            Spacer(minLength: 0)
                            Image(systemName: "chevron.down").font(.caption)
                        }
                        .frame(minHeight: 58).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("planner.stops")
                    AtlasDivider()
                }
                endpointButton("Destination", place: destination, fallback: "Choose a destination") {
                    selecting = .destination
                }
            }
            .sheet(isPresented: $managingStops) {
                stopEditor.atlasPresentation(0.42)
            }
            if start != nil, destination != nil, !sameEndpoint {
                Button {
                    (start, destination) = (destination, start)
                    stops.reverse()
                    calculationError = nil
                } label: {
                    Image(systemName: "arrow.up.arrow.down")
                        .foregroundStyle(AtlasStyle.accent)
                        .frame(width: 48, height: 48)
                        .background(AtlasStyle.surface, in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Reverse direction")
            }
        }
        .padding(.horizontal, 16)
        .background(AtlasStyle.subtle, in: RoundedRectangle(cornerRadius: 20))
        .disabled(calculating)
    }

    private var stopEditor: some View {
        AtlasSheet(title: "Route stops", back: { managingStops = false }) {
            ForEach(stops.indices, id: \.self) { index in
                HStack(spacing: 4) {
                    Button { selecting = .stop(index) } label: {
                        HStack {
                            Text(String(index + 1)).font(.caption.bold())
                                .frame(width: 24, height: 24).foregroundStyle(AtlasStyle.onAccent)
                                .background(AtlasStyle.accent, in: Circle())
                            Text(stops[index].displayName).font(.callout.bold())
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }.frame(minHeight: 44)
                    }
                    if index > 0 {
                        stopAction("Move up", "chevron.up") { stops.swapAt(index, index - 1) }
                    }
                    if index + 1 < stops.count {
                        stopAction("Move down", "chevron.down") { stops.swapAt(index, index + 1) }
                    }
                    stopAction("Remove stop", "xmark") {
                        stops.remove(at: index)
                        if stops.isEmpty { managingStops = false }
                    }
                }
                .buttonStyle(.plain)
            }
            Button { selecting = .stop(stops.count) } label: {
                Label("Add stop", systemImage: "plus").frame(minHeight: 44)
            }
        } footer: {
            AtlasFooter {
                Button("Done") { managingStops = false }.buttonStyle(AtlasActionStyle())
            }
        }
        .sheet(item: $selecting) { placePicker(for: $0) }
    }

    private func stopAction(_ name: String, _ symbol: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol).frame(width: 44, height: 44)
                .background(AtlasStyle.subtle, in: Circle())
        }.accessibilityLabel(Text(name))
    }

    private var gradePicker: some View {
        HStack(spacing: 0) {
            ForEach(1...6, id: \.self) { value in
                Button {
                    grade = value
                    showingGrade = false
                } label: {
                    Text(String(value)).font(.callout.weight(.semibold))
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .foregroundStyle(grade == value ? AtlasStyle.onAccent : AtlasStyle.muted)
                        .background(grade == value ? AtlasStyle.accent : .clear, in: Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Grade \(value)")
                .accessibilityAddTraits(grade == value ? .isSelected : [])
            }
        }
        .padding(4)
        .background(AtlasStyle.subtle, in: Capsule())
        .disabled(calculating)
    }

    private var gradeDescription: String {
        let levels = ["Ungraded", "Easy paths", "Mountain paths", "Demanding mountain paths",
                      "Alpine trails", "Demanding alpine trails", "Difficult alpine trails"]
        return "Grade \(grade) · \(levels[grade])"
    }

    private func placePicker(for endpoint: Endpoint) -> some View {
        var currentLocation: (() -> Void)?
        if endpoint == .start {
            currentLocation = { useCurrentLocation() }
        }
        return ExplorePlaceSearch(index: resources.places, useCurrentLocation: currentLocation) { place in
            switch endpoint {
            case .start:
                start = place
                location.cancelFix(for: .planner)
            case .destination:
                destination = place
            case .stop(let index):
                if index == stops.count { stops.append(place) }
                else { stops[index] = place }
            }
            calculationError = nil
            selecting = nil
        }
        .atlasPresentation(0.39)
    }

    private func useCurrentLocation() {
        start = nil
        calculationError = nil
        selecting = nil
        location.requestFix(for: .planner)
    }

    private func endpointButton(_ title: String, place: Place?, fallback: String,
                                select: @escaping () -> Void) -> some View {
        Button(action: select) {
            HStack(spacing: 12) {
                Image(systemName: title == "Start" ? "circle.circle" : (title == "Destination" ? "flag" : "mappin"))
                    .frame(width: 22)
                    .foregroundStyle(AtlasStyle.accent)
                VStack(alignment: .leading, spacing: 4) {
                    Text(title)
                        .font(.subheadline)
                        .foregroundStyle(AtlasStyle.muted)
                    Text(place?.displayName ?? fallback).font(.callout.weight(.medium))
                }
                Spacer(minLength: 0)
            }
            .padding(.vertical, 8)
            .frame(minHeight: 58)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
        .accessibilityValue(place?.name ?? fallback)
    }

    private var sameEndpoint: Bool {
        zip(itinerary, itinerary.dropFirst()).contains { a, b in
            a.latE7 == b.latE7 && a.lonE7 == b.lonE7
        }
    }

    private func calculate() {
        guard request == nil, selecting == nil, !sameEndpoint, let destination else { return }
        let from: MapPoint?
        if let start { from = MapPoint(latE7: start.latE7, lonE7: start.lonE7) }
        else { from = location.recentFix.flatMap { MapPoint(coordinate: $0.coordinate) } }
        guard let from else { location.requestFix(for: .planner); return }
        request = Task {
            defer { request = nil }
            let calculated = await route.calculate(
                resources: resources, from: from,
                to: MapPoint(latE7: destination.latE7, lonE7: destination.lonE7),
                destination: destination.name, grade: grade,
                stops: stops.map { MapPoint(latE7: $0.latE7, lonE7: $0.lonE7) }
            )
            guard !Task.isCancelled, selecting == nil else { return }
            guard calculated else { calculationError = route.error; return }
            showRoute(start, stops, destination)
            dismiss()
        }
    }
}
