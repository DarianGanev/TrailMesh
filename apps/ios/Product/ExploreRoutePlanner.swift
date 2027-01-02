import CoreLocation
import Observation
import SwiftUI
import TrailMeshMaps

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
    private let draw: () -> Void
    private let markStops: ([Place], [MapPoint]) -> Void
    @State private var selecting: Endpoint?
    @State private var request: Task<Void, Never>?
    @State private var grade: Int
    @State private var calculationError: String?

    init(resources: ExploreMapResources, initialStart: Place?, initialStops: [Place], initialDestination: Place?, initialGrade: Int? = nil, editing: Bool,
         route: ExploreRoute, location: ExploreLocation, reopen: Bool, draw: @escaping () -> Void, markStops: @escaping ([Place], [MapPoint]) -> Void,
         showRoute: @escaping (Place?, [Place], Place) -> Void) {
        self.resources = resources
        self.editing = editing
        self.route = route
        self.location = location
        self.reopen = reopen
        self.draw = draw
        self.markStops = markStops
        self.showRoute = showRoute
        _start = State(initialValue: initialStart)
        _stops = State(initialValue: initialStops)
        _destination = State(initialValue: initialDestination)
        _grade = State(initialValue: initialGrade ?? (editing ? route.maximumTrailGrade : -1))
    }

    enum Endpoint: Hashable, Identifiable {
        case start, destination, stop(Int)
        var id: Self { self }
    }

    var body: some View {
        AtlasSheet(title: editing ? "Edit route" : "Plan a hike", back: backToPreview, largeTitle: true) {
            endpoints
            if !editing && route.result == nil {
                Button(action: draw) { Label("Draw a path", systemImage: "pencil").frame(minHeight: 44) }
                    .disabled(calculating)
            }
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
            ForEach([-1, 1, 2, 3, 4, 5, 6], id: \.self) { value in
                Button {
                    grade = value
                    showingGrade = false
                } label: {
                    Text(value == -1 ? "Auto" : String(value)).font(.callout.weight(.semibold))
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
        if grade == -1 { return "Automatic · Lowest grade with a route" }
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
