import CoreLocation
import MapLibre
import UIKit
import SwiftUI
import TrailMeshMaps
import TrailMeshReports

extension ExploreView {
    private var showingPreferences: Bool {
        showingLayers || showingSettings || showingRoutes || confirmingEndHike
    }

    @ViewBuilder
    func mapHeader(_ resources: ExploreMapResources, mapLoaded: Bool) -> some View {
        if showingPreferences {
            Color.clear
                .contentShape(Rectangle())
                .ignoresSafeArea()
                .onTapGesture {
                    showingSettings = false
                    showingLayers = false
                }
        } else if showingPlaceDetails, let place = selectedPlace {
            placeNavigation(place)
        } else if route.result != nil && !route.navigating && !pickingMapPoint {
            previewNavigation
        } else if route.navigating && !pickingMapPoint {
            hikeNavigation
        } else if !pickingMapPoint && route.result == nil {
            mapHeading(resources)
                .frame(maxWidth: .infinity, alignment: .leading)
                .opacity(mapLoaded ? 1 : 0)
                .accessibilityHidden(!mapLoaded)
                .padding(.leading, 16)
                .padding(.trailing, 72)
                .padding(.top, 8)
                .padding(.bottom, 35)
                .background(alignment: .top) {
                    LinearGradient(colors: [AtlasStyle.mapWash.opacity(0.96), .clear],
                                   startPoint: .top, endPoint: .bottom)
                        .ignoresSafeArea(edges: .top)
                        .allowsHitTesting(false)
                }
                .allowsHitTesting(false)
        }
    }

    @ViewBuilder
    var mapSettings: some View {
        if !showingPreferences && !pickingMapPoint && !showingPlaceDetails && route.result == nil {
            settingsButton
                .padding(.trailing, 16)
                .padding(.top, 4)
        }
    }

    func mapFooter(mapLoaded: Bool) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            if !showingPreferences && !pickingMapPoint && route.result != nil && (route.navigating ? showingHikePanel : !fullscreenRoute) {
                mapTools(mapLoaded: mapLoaded)
                    .frame(maxWidth: .infinity, alignment: .trailing)
                    .padding(.bottom, 18)
            }
            if !mapLoaded {
                ProgressView("Opening map…")
                    .padding(12)
                    .background(.regularMaterial, in: Capsule())
            }
            if pickingMapPoint {
                mapPickerControls
            } else if let result = route.result {
                if routeGap.count == 2 && acceptedGap != route.geometryID && !route.navigating {
                    gapPanel(routeGap)
                } else if fullscreenRoute && !route.navigating {
                    HStack(alignment: .bottom) {
                        Button {
                            fullscreenRoute = false
                            cameraRequest = ExploreCameraRequest(command: .route(result.points))
                        } label: {
                            Label("Route details", systemImage: "chevron.up")
                        }
                        .buttonStyle(AtlasActionStyle(expanded: false))
                        Spacer(minLength: 4)
                        mapTools(mapLoaded: mapLoaded)
                    }
                    .padding(.horizontal, 4)
                    .padding(.bottom, 54)
                } else if route.navigating && !showingHikePanel {
                    mapHomeActions(mapLoaded: mapLoaded)
                        .padding(.horizontal, 4)
                        .padding(.bottom, 22)
                } else {
                    routeControls(result)
                }
            }
            if let locationNotice, !pickingMapPoint {
                HStack {
                    Text(locationNotice).font(.subheadline)
                    Spacer(minLength: 0)
                    Button {
                        self.locationNotice = nil
                    } label: {
                        Image(systemName: "xmark").frame(width: 44, height: 44)
                    }
                    .accessibilityLabel("Dismiss location message")
                }
                .padding(.leading, 12)
                .background(.background, in: RoundedRectangle(cornerRadius: 16))
            }
            if let reportNotice, !pickingMapPoint {
                Text(reportNotice)
                    .font(.subheadline)
                    .padding(12)
                    .background(.background, in: RoundedRectangle(cornerRadius: 12))
                    .accessibilityAddTraits(.updatesFrequently)
                    .onTapGesture { self.reportNotice = nil }
            }
            if !pickingMapPoint {
                if !showingPreferences && route.result == nil {
                    mapHomeActions(mapLoaded: mapLoaded)
                        .padding(.horizontal, 4)
                        .padding(.bottom, 22)
                    mapTabs
                        .disabled(!mapLoaded)
                } else if route.navigating && !showingHikePanel {
                    mapTabs
                        .padding(.top, -6)
                        .frame(maxWidth: .infinity, alignment: .trailing)
                        .disabled(!mapLoaded)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 12)
        .padding(.bottom, 12)
        .opacity(showingPlaceDetails || showingPreferences ? 0 : 1)
        .allowsHitTesting(!showingPlaceDetails && !showingPreferences)
        .accessibilityHidden(showingPlaceDetails || showingPreferences)
    }

    var routeOriginSummary: String {
        let start = routeStart?.displayName ?? "Current location"
        return ([start] + routeStops.map(\.displayName) + [routeEnd?.displayName ?? route.destination]).joined(separator: " → ")
    }

    private var settingsButton: some View {
        mapTool("Settings", icon: "slider.horizontal.3") { showingSettings = true }
            .exploreGlass(in: Circle())
    }

    private var previewNavigation: some View {
        HStack {
            Spacer()
            settingsButton
        }
        .padding(.horizontal, 16)
        .padding(.top, 4)
    }

    private func placeNavigation(_ place: Place) -> some View {
        let saved = bookmarks.contains(place.id)
        return HStack {
            mapTool("Back to map", icon: "chevron.left") { showingPlaceDetails = false }.exploreGlass(in: Circle())
            Spacer()
            mapTool(saved ? "Remove from Saved" : "Save", icon: saved ? "bookmark.fill" : "bookmark") {
                var ids = bookmarks
                if saved { ids.remove(place.id) } else { ids.insert(place.id) }
                savedPlaces = ids.sorted().joined(separator: "|")
            }.exploreGlass(in: Circle())
        }
        .padding(.horizontal, 16)
        .padding(.top, 4)
    }

    private var hikeNavigation: some View {
        HStack(alignment: .top) {
            VStack(alignment: .leading, spacing: 4) {
                Text(routeEnd?.displayName ?? route.destination)
                    .font(.subheadline.weight(.medium)).foregroundStyle(AtlasStyle.muted)
                Text(hikeInstruction).font(.title3.bold())
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(14)
            .background(AtlasStyle.surface, in: RoundedRectangle(cornerRadius: 20))
            settingsButton
        }
        .padding(.horizontal, 16)
        .padding(.top, 4)
    }

    private func mapHeading(_ resources: ExploreMapResources) -> some View {
        let manifest = resources.region.manifest
        let region = outsideRegion ? "Bulgaria" : manifest.id == RilaRegion.id ? "Rila" : manifest.name
        return VStack(alignment: .leading, spacing: 3) {
            if let selectedPlace, visiblePlaceID == selectedPlace.id {
                Text(region).font(.subheadline.weight(.semibold)).foregroundStyle(AtlasStyle.muted)
                Text(selectedPlace.name).font(.largeTitle.weight(.semibold))
            } else {
                Text(region).font(.system(size: 32, weight: .bold)).tracking(-1)
            }
        }
        .foregroundStyle(AtlasStyle.ink)
        .accessibilityAddTraits(.isHeader)
    }

    @ViewBuilder private var planButton: some View {
        if route.navigating {
            Button { showingHikePanel = true } label: {
                Label("Active hike", systemImage: "point.topleft.down.to.point.bottomright.curvepath")
            }
            .buttonStyle(AtlasActionStyle(expanded: false))
        } else {
            newPlanButton
        }
    }

    private var newPlanButton: some View {
        Button {
            plannerStart = nil
            plannerStops = []
            plannerDestination = selectedPlace.flatMap { mapViewport.contains($0) ? $0 : nil }
            editingRoute = false
            showingRoutes = true
        } label: {
            Label("Plan a hike", systemImage: "point.topleft.down.to.point.bottomright.curvepath")
                .font(.callout.weight(.semibold))
                .foregroundStyle(.white)
                .padding(.horizontal, 18)
                .frame(minHeight: 52)
                .background(Color(red: 20/255, green: 79/255, blue: 198/255), in: Capsule())
        }
        .buttonStyle(.plain)
    }

    private func mapHomeActions(mapLoaded: Bool) -> some View {
        let search = Button { showingSearch = true } label: {
            Label("Search", systemImage: "magnifyingglass")
                .font(.callout.weight(.medium))
                .padding(.horizontal, 16)
                .frame(minHeight: 48)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Find a place")
        .exploreGlass(in: Capsule())

        return HStack(alignment: .bottom, spacing: 8) {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) {
                    planButton
                    search
                }.fixedSize()
                HStack(spacing: 8) {
                    planButton
                    Button { showingSearch = true } label: {
                        Image(systemName: "magnifyingglass").frame(width: 48, height: 48)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Find a place")
                    .exploreGlass(in: Circle())
                }.fixedSize()
                VStack(alignment: .leading, spacing: 8) {
                    planButton
                    search
                }
            }
            .disabled(!mapLoaded)
            Spacer(minLength: 0)
            mapTools(mapLoaded: mapLoaded)
        }
    }

    private var mapTabs: some View {
        SlidingTabs { tab in
            switch tab {
            case 1: openReports()
            case 2: showingNearby = true
            case 3: showingSaved = true
            default: selectedPlace = nil
            }
        } content: {
            HStack(spacing: 0) {
            mapTab("Map", "map", selected: true) { selectedPlace = nil }
            mapTab("Reports", "message", action: openReports)
            mapTab(nearby.state == .running ? "Sharing" : "Nearby", "antenna.radiowaves.left.and.right") {
                showingNearby = true
            }
            mapTab("Saved", "bookmark") { showingSaved = true }
            }
        }
        .padding(4)
        .exploreGlass(in: Capsule())
    }

    func mapTab(_ title: String, _ symbol: String, selected: Bool = false,
                        action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: symbol).font(.system(size: 18))
                Text(title).font(.caption.weight(.medium)).lineLimit(1).minimumScaleFactor(0.75)
            }
            .frame(maxWidth: .infinity, minHeight: 52)
            .contentShape(Rectangle())
            .foregroundStyle(selected ? AtlasStyle.accent : AtlasStyle.ink)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(title))
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private func mapTools(mapLoaded: Bool) -> some View {
        VStack(spacing: 0) {
            mapTool("Map layers", icon: "square.3.layers.3d") { showingLayers = true }
            toolDivider
            if let result = route.result, !route.navigating {
                mapTool(fullscreenRoute ? "Show details" : "Fit route", icon: fullscreenRoute ? "arrow.down.right.and.arrow.up.left" : "viewfinder") {
                    fullscreenRoute.toggle()
                    cameraRequest = ExploreCameraRequest(command: fullscreenRoute ? .fullscreen(result.points) : .route(result.points))
                }
                toolDivider
            }
            mapTool("My location", icon: "scope", action: locateOnMap)
                .disabled(!mapLoaded)
        }
        .padding(.vertical, 2)
        .exploreGlass(in: RoundedRectangle(cornerRadius: 23))
    }

    func mapTool(_ title: String, icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon)
                .labelStyle(.iconOnly)
                .foregroundStyle(AtlasStyle.ink)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var toolDivider: some View {
        Divider().frame(width: 23)
    }

    private func locateOnMap() {
        locationNotice = nil
        if let fix = location.recentFix, let point = MapPoint(coordinate: fix.coordinate) {
            guard canView(point) else {
                locationNotice = "Your location is outside this downloaded map."
                return
            }
            centerMap(on: point)
        } else {
            locating = true
            location.requestFix(for: .map)
            if let issue = location.issue { showLocationIssue(issue) }
        }
    }

    func leavePointPicker() {
        pickCenterRequest = nil
        pickerNotice = nil
        if pickingNearbyArea {
            pickingNearbyArea = false
            showingNearby = true
        } else {
            pickingReportLocation = false
            reportDestination = .compose
        }
    }

    var selectedReportID: String? {
        if case .details(let report)? = reportDestination { return report.bundleID }
        return nil
    }

    func showLocationIssue(_ issue: ExploreLocation.Issue) {
        locationNotice = issue == .denied ? "Location access is off. You can still search the map." : "Couldn’t get your location."
        locating = false
    }

    private var hikeInstruction: String {
        if location.issue == .denied { return "Location access is off" }
        guard let fix = location.recentFix else { return "Waiting for your location" }
        if let point = MapPoint(coordinate: fix.coordinate), !covered(point) {
            return "You’re outside this downloaded map"
        }
        return route.turnInstruction ?? "Follow the trail shown on the map"
    }

    private var mapPickerControls: some View {
        mapControlPanel {
            HStack {
                Button(action: leavePointPicker) {
                    Image(systemName: "chevron.left").frame(width: 44, height: 44)
                        .background(AtlasStyle.subtle, in: Circle())
                }
                .accessibilityLabel(pickingNearbyArea ? "Back to Nearby" : "Back to report")
                Text(pickingNearbyArea ? "Set sharing area" : "Set report location")
                    .font(.title2.bold()).frame(maxWidth: .infinity, alignment: .leading)
                Button {
                    pickCenterRequest = nil
                    pickerNotice = nil
                    pickingNearbyArea = false
                    pickingReportLocation = false
                } label: {
                    Image(systemName: "xmark").frame(width: 44, height: 44)
                        .background(AtlasStyle.subtle, in: Circle())
                }
                .accessibilityLabel("Close")
            }
            HStack(spacing: 14) {
                if pickingNearbyArea {
                    Circle().fill(AtlasStyle.accent.opacity(0.1))
                        .overlay(Circle().stroke(AtlasStyle.accent, lineWidth: 1.5))
                        .overlay(Circle().fill(AtlasStyle.accent).frame(width: 8, height: 8))
                        .frame(width: 82, height: 82).accessibilityHidden(true)
                }
                Text(pickerNotice ?? (pickingNearbyArea ? "Move the map to set the center of your 5 km sharing area."
                                                        : "Move the map until the pin marks what you saw."))
                    .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            }
            .padding(.vertical, 8)
            Button { pickCenterRequest = UUID() } label: {
                Label("Use map center", systemImage: "checkmark")
            }.buttonStyle(AtlasActionStyle())
        }
    }
}

private struct SlidingTabs<Content: View>: View {
    let select: (Int) -> Void
    @ViewBuilder let content: () -> Content
    @GestureState private var finger: CGFloat? = nil

    var body: some View {
        GeometryReader { proxy in
            let cell = max(1, proxy.size.width / 4)
            content()
                .background(alignment: .leading) {
                    Capsule().fill(AtlasStyle.subtle)
                        .frame(width: cell)
                        .offset(x: min(3 * cell, max(0, (finger ?? 0) - cell / 2)))
                }
                .contentShape(Rectangle())
                .highPriorityGesture(DragGesture(minimumDistance: 6)
                    .updating($finger) { value, state, _ in state = value.location.x }
                    .onEnded { value in
                        guard (0...proxy.size.height).contains(value.location.y) else { return }
                        select(min(3, max(0, Int(value.location.x / cell))))
                    })
        }
        .frame(height: 52)
    }
}
