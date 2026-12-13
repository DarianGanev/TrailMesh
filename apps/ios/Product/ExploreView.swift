import CoreLocation
import MapLibre
import UIKit
import SwiftUI
import TrailMeshMaps
import TrailMeshReports

struct ExploreView: View {
    private enum ReportDestination: Identifiable {
        case list, compose, details(StoredReport), routeReports
        var id: String {
            switch self {
            case .list: "reports"
            case .compose: "compose"
            case .routeReports: "route-reports"
            case .details(let report): report.bundleID
            }
        }
    }

    @State private var model = ExploreModel.forLaunch()
    @State private var route = ExploreRoute()
    @State private var location = ExploreLocation()
    @State private var showingRoutes = false
    @State private var plannerDestination: Place?
    @State private var plannerStart: Place?
    @State private var routeStart: Place?
    @State private var routeEnd: Place?
    @State private var editingRoute = false
    @State private var showingRouteDetails = false
    private enum RouteDetailsAction { case edit, reports }
    @State private var routeDetailsAction: RouteDetailsAction?
    @State private var showingHikePanel = true
    @State private var confirmingEndHike = false
    @State private var showingPlaceDetails = false
    @State private var planAfterPlaceDetails = false
    @State private var followsHikePosition = true
    @State private var locating = false
    @State private var locationNotice: String?
    @State private var reports = ExploreReports()
    @State private var reportDraft = ExploreReportDraft()
    @State private var reportDestination: ReportDestination?
    @State private var pickingReportLocation = false
    @State private var pickingNearbyArea = false
    @State private var showingNearby = false
    @State private var nearby = FieldNearbySession()
    @State private var pickerNotice: String?
    @State private var pickCenterRequest: UUID?
    @State private var reportNotice: String?
    private struct MarkerRefresh: Equatable {
        let styleURL: URL
        let revision: UUID
        let foreground: Bool
    }

    @State private var markerRevision = UUID()
    @State private var reportClock = Date.now
    @State private var showingOfflineMaps = false
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.dynamicTypeSize) private var typeSize
    @AppStorage(AtlasAppearance.preferenceKey) private var appearance = AtlasAppearance.system
    @AppStorage("trailmesh.completedWelcome") private var completedWelcome = false
    @State private var showingWelcome = false
    @State private var initialMapCheckComplete = false
    @State private var showingSettings = false
    @State private var showCatalogAfterWelcome = false
    @State private var replayAfterSettings = false
    @State private var openReportsAfterSettings = false
    @State private var needsMapForNearby = false
    @AppStorage("trailmesh.launchMapCreditSeen") private var launchMapCreditSeen = false
    @State private var showingSearch = false
    @State private var selectedPlace: Place?
    @State private var visiblePlaceID: String?
    @State private var mapViewport = ExploreMapViewport()
    @State private var cameraRequest: ExploreCameraRequest?
    @State private var loadedStyleURL: URL?
    #if TRAILMESH_DEVELOPMENT
    @StateObject private var diagnostics = ReportDevelopmentModel()
    @State private var showingDiagnostics = false
    @State private var openDiagnosticsAfterSettings = false
    #endif

    var body: some View {
        NavigationStack {
            Group {
                switch model.state {
                case .checking:
                    ProgressView("Checking saved maps…")
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                case .removing:
                    ProgressView("Removing map…")
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                case .needsDownload:
                    missingMapPage(
                        title: "No maps downloaded",
                        detail: "Choose a region to see trails and plan hikes offline."
                    )
                case .downloading:
                    missingMapPage(
                        title: "Downloading a map",
                        detail: "Follow the download or cancel it in Offline maps."
                    )
                case .ready(let resources):
                    mapPage(resources)
                case .needsRepair:
                    missingMapPage(title: "The saved map needs attention", detail: "Open Offline maps to replace the download.")
                case .downloadFailed:
                    missingMapPage(title: "The map couldn’t download", detail: "Check your connection and try again in Offline maps.")
                case .mapFailed:
                    missingMapPage(title: "The saved map couldn’t open", detail: "Open Offline maps to try again.")
                }
            }
            .background(AtlasStyle.surface)
            .allowsHitTesting(initialMapCheckComplete)
            .accessibilityHidden(!initialMapCheckComplete)
            .overlay {
                if !initialMapCheckComplete { AtlasStartup(showMapCredit: !launchMapCreditSeen) }
            }
            .toolbar(.hidden, for: .navigationBar)
            .onChange(of: scenePhase, initial: true) { _, phase in
                synchronizeNearbyForeground()
                location.setForeground(phase != .background)
                if phase == .active {
                    markerRevision = UUID()
                    reportClock = .now
                    if case .list? = reportDestination {
                        Task { await reports.page(in: activeManifest) }
                    }
                }
            }
            .onChange(of: showsMap) { _, ready in
                if !ready {
                    clearRoute()
                    selectedPlace = nil
                    showingPlaceDetails = false
                    visiblePlaceID = nil
                    cameraRequest = nil
                    pickingReportLocation = false
                    pickingNearbyArea = false
                    reportDestination = nil
                    showingNearby = false
                    if nearby.intended { nearby.stop() }
                }
            }
            .sheet(item: $reportDestination) { destination in
                reportSheet(destination)
            }
            .confirmationDialog("End hike?", isPresented: $confirmingEndHike, titleVisibility: .visible) {
                Button("End hike", role: .destructive, action: stopHike)
                Button("Keep hiking", role: .cancel) {}
            }
            .sheet(isPresented: $showingOfflineMaps) {
                AtlasOfflineMaps(model: model, showOnMap: showRegionOnMap).atlasPresentation(0.42)
            }
            .sheet(isPresented: $showingSettings, onDismiss: completeSettingsAction) {
                AtlasSettings(appearance: $appearance, model: model, location: location,
                              openWalkthrough: {
                                  replayAfterSettings = true
                                  showingSettings = false
                              }, openReports: {
                                  openReportsAfterSettings = true
                                  showingSettings = false
                              }, showRegion: showRegionOnMap, openDiagnostics: settingsDiagnosticsAction)
                    .atlasPresentation(0.70)
            }
            .fullScreenCover(isPresented: $showingWelcome, onDismiss: openCatalogAfterWelcome) {
                AtlasWelcome { chooseMap in
                    completedWelcome = true
                    showCatalogAfterWelcome = chooseMap
                    showingWelcome = false
                }
                .interactiveDismissDisabled()
            }
            .alert("Nearby", isPresented: $needsMapForNearby) {
                Button("Browse offline maps") { showingOfflineMaps = true }
                Button("Close", role: .cancel) {}
            } message: {
                Text("Download a map to choose an area or plan a route for sharing.")
            }
            #if TRAILMESH_DEVELOPMENT
            .sheet(isPresented: $showingDiagnostics, onDismiss: refreshAfterDiagnostics) {
                ReportDevelopmentView(model: diagnostics)
            }
            .onChange(of: showingDiagnostics) { _, _ in synchronizeNearbyForeground() }
            #endif
        }
        .preferredColorScheme(appearance.scheme)
        .tint(AtlasStyle.accent)
        .task {
            guard !initialMapCheckComplete else { return }
            let clock = ContinuousClock()
            let earliestDismissal = clock.now + .milliseconds(launchMapCreditSeen ? 1_800 : 5_000)
            await model.reopen()
            do { try await clock.sleep(until: earliestDismissal) }
            catch { return }
            initialMapCheckComplete = true
            launchMapCreditSeen = true
            if !completedWelcome { showingWelcome = true }
        }
    }

    private func showRegionOnMap() {
        selectedPlace = nil
        cameraRequest = ExploreCameraRequest(command: .overview)
        showingOfflineMaps = false
        showingSettings = false
    }

    private var settingsDiagnosticsAction: (() -> Void)? {
        #if TRAILMESH_DEVELOPMENT
        return {
            openDiagnosticsAfterSettings = true
            showingSettings = false
        }
        #else
        return nil
        #endif
    }

    private func completeSettingsAction() {
        #if TRAILMESH_DEVELOPMENT
        if openDiagnosticsAfterSettings {
            openDiagnosticsAfterSettings = false
            showingDiagnostics = true
            return
        }
        #endif
        if replayAfterSettings {
            replayAfterSettings = false
            showingWelcome = true
        } else if openReportsAfterSettings {
            openReportsAfterSettings = false
            openReports()
        }
    }

    private func openCatalogAfterWelcome() {
        guard showCatalogAfterWelcome else { return }
        showCatalogAfterWelcome = false
        showingOfflineMaps = true
    }

    private var activeManifest: RegionManifest? {
        if case .ready(let resources) = model.state { return resources.region.manifest }
        return nil
    }

    private func openReports() {
        reportNotice = nil
        reportDestination = .list
    }

    @ViewBuilder
    private func reportSheet(_ destination: ReportDestination) -> some View {
        switch destination {
        case .list:
            let manifest = activeManifest
            let compose: (() -> Void)? = manifest.map { _ in
                {
                    reportDraft = ExploreReportDraft()
                    reportDestination = .compose
                }
            }
            let showOnMap: ((StoredReport) -> Void)? = manifest.map { _ in
                { report in showReportOnMap(report) }
            }
            ExploreReportsList(entries: reports, manifest: manifest, compose: compose, onMap: showOnMap) {
                markerRevision = UUID()
            }
            .atlasPresentation(0.56)
        case .compose:
            if let manifest = activeManifest {
                ExploreReportComposer(form: reportDraft, reports: reports, location: location, manifest: manifest) {
                    reportDestination = nil
                    pickerNotice = nil
                    pickingReportLocation = true
                } saved: { point in
                    reportDestination = nil
                    reportNotice = "Report saved on this phone."
                    cameraRequest = ExploreCameraRequest(command: .location(point))
                    markerRevision = UUID()
                } refreshMarkers: {
                    markerRevision = UUID()
                }
                .atlasPresentation(0.74)
            }
        case .details(let report):
            ExploreReportDetails(report: report).atlasPresentation(0.53, translucent: false)
        case .routeReports:
            if let manifest = activeManifest, let result = route.result {
                ExploreScopedReports(
                    title: "Reports along the route", manifest: manifest,
                    context: (try? result.reportRelevance()).map { RelevanceContext(route: $0) },
                    receiptRevision: nearby.receiptRevision,
                    onMap: showReportOnMap
                )
                .atlasPresentation(0.53, translucent: false)
            }
        }
    }

    private func showReportOnMap(_ report: StoredReport) {
        reportDestination = nil
        showingPlaceDetails = false
        if route.navigating { followsHikePosition = false }
        let point = MapPoint(latE7: report.latitude, lonE7: report.longitude)
        cameraRequest = ExploreCameraRequest(command: .location(point))
    }

    private var pickingMapPoint: Bool { pickingReportLocation || pickingNearbyArea }

    private func synchronizeNearbyForeground() {
        let active = scenePhase == .active
        #if TRAILMESH_DEVELOPMENT
        if showingDiagnostics {
            nearby.setForeground(false)
            diagnostics.setForeground(active)
        } else {
            diagnostics.setForeground(false)
            nearby.setForeground(active)
        }
        #else
        nearby.setForeground(active)
        #endif
    }

    private var showsMap: Bool {
        if case .ready = model.state { return true }
        return false
    }

    #if TRAILMESH_DEVELOPMENT
    private func refreshAfterDiagnostics() {
        if case .ready = model.state {
            markerRevision = UUID()
            return
        }
        Task { await model.reopen() }
    }
    #endif

    private func mapPage(_ resources: ExploreMapResources) -> some View {
        let mapLoaded = loadedStyleURL == resources.styleURL
        return ZStack {
            InteractiveRilaMap(
                resources: resources, viewport: mapViewport, cameraRequest: cameraRequest,
                route: route.result, routeID: route.geometryID,
                currentPosition: location.recentFix.flatMap { MapPoint(coordinate: $0.coordinate) },
                reports: reports.mapReports(in: resources.region.manifest, at: reportClock),
                selectedReportID: selectedReportID,
                pickingReportLocation: pickingMapPoint,
                pickCenterRequest: pickCenterRequest,
                selectedPlace: selectedPlace,
                onPlaceVisibility: { visiblePlaceID = $0 },
                onPlace: { place in
                    guard initialMapCheckComplete, mapLoaded, !pickingMapPoint,
                          !showingRoutes, reportDestination == nil else { return }
                    selectedPlace = place
                    showingPlaceDetails = true
                },
                onReport: { reportDestination = .details($0) },
                onPickReportLocation: { point in
                    guard pickingMapPoint else { return }
                    guard resources.region.manifest.contains(point) else {
                        pickerNotice = "Pick a point within the downloaded map."
                        return
                    }
                    if pickingNearbyArea {
                        nearby.chooseArea(point)
                    } else {
                        reportDraft.position = .init(point: point, accuracy: 100, isGPS: false)
                    }
                    leavePointPicker()
                },
                onLoaded: { loadedStyleURL = resources.styleURL },
                onFailure: { model.mapDidFail(resources) }
            )
            .id(resources.styleURL)
            .ignoresSafeArea()
            if pickingMapPoint && mapLoaded {
                Image(systemName: "scope")
                    .font(.title2.weight(.semibold))
                    .foregroundStyle(AtlasStyle.ink)
                    .frame(width: 44, height: 44)
                    .background(.regularMaterial, in: Circle())
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
                    .ignoresSafeArea()
            }
        }
        .overlay(alignment: .top) {
            if !pickingMapPoint {
                mapHeading(resources)
                .frame(maxWidth: .infinity, alignment: .leading)
                .opacity(mapLoaded ? 1 : 0)
                .accessibilityHidden(!mapLoaded)
                .padding(.horizontal, 20)
                .padding(.top, 29)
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
        .overlay(alignment: .bottom) {
            VStack(alignment: .leading, spacing: 10) {
                if !pickingMapPoint {
                    mapTools(mapLoaded: mapLoaded)
                        .frame(maxWidth: .infinity, alignment: .trailing)
                        .padding(.bottom, route.result != nil || locationNotice != nil || reportNotice != nil ? 0 : 16)
                }
                if !mapLoaded {
                    ProgressView("Opening map…")
                        .padding(12)
                        .background(.regularMaterial, in: Capsule())
                }
                if pickingMapPoint {
                    mapPickerControls
                } else if let result = route.result {
                    routeControls(result)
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
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 8) {
                            if route.result == nil { planButton }
                            Spacer(minLength: 0)
                            reportSharingPill(mapAvailable: true)
                        }
                        VStack(alignment: .leading, spacing: 8) {
                            if route.result == nil { planButton }
                            reportSharingPill(mapAvailable: true)
                        }
                    }
                    .disabled(!mapLoaded)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 18)
            .padding(.bottom, 8)
        }
        .task(id: MarkerRefresh(styleURL: resources.styleURL, revision: markerRevision,
                                foreground: scenePhase != .background)) {
            guard scenePhase != .background else { return }
            await reports.refreshMapReports(in: resources.region.manifest)
        }
        .task(id: resources.styleURL) {
            while !Task.isCancelled {
                guard (try? await Task.sleep(for: .seconds(15))) != nil else { return }
                let now = Date.now
                if reports.discardExpiredMarkers(at: now) { markerRevision = UUID() }
                reportClock = now
            }
        }
        .task(id: nearby.receiptRevision) {
            guard nearby.receiptRevision != 0 else { return }
            do {
                try await Task.sleep(for: .milliseconds(350))
                markerRevision = UUID()
                reportClock = .now
                if case .list? = reportDestination { await reports.page(in: resources.region.manifest) }
            } catch {}
        }
        .sheet(isPresented: $showingNearby) {
            FieldNearbyView(nearby: nearby, route: route.result) {
                showingNearby = false
                pickerNotice = nil
                pickingNearbyArea = true
            }
            .atlasPresentation(0.68)
        }
        .onChange(of: location.fix) { _, fix in
            route.updateGuidance(using: location.recentFix)
            guard !pickingMapPoint, locating || (route.navigating && followsHikePosition),
                  let fix, location.recentFix != nil,
                  let point = MapPoint(coordinate: fix.coordinate) else { return }
            if resources.region.manifest.contains(point) {
                cameraRequest = ExploreCameraRequest(command: .location(point))
            } else if locating {
                locationNotice = "Your location is outside this downloaded map."
            }
            locating = false
        }
        .onChange(of: location.issue) { _, issue in
            guard locating, let issue else { return }
            showLocationIssue(issue)
        }
        .sheet(isPresented: $showingPlaceDetails, onDismiss: openPlannerAfterPlaceDetails) {
            if let place = selectedPlace {
                ExplorePlaceDetails(
                    place: place, manifest: resources.region.manifest,
                    canPlan: !route.navigating,
                    receiptRevision: nearby.receiptRevision,
                    plan: {
                        editingRoute = false
                        plannerStart = nil
                        plannerDestination = place
                        planAfterPlaceDetails = true
                        showingPlaceDetails = false
                    },
                    showReportOnMap: showReportOnMap
                )
                .atlasPresentation(0.57, translucent: false)
            }
        }
        .sheet(isPresented: $showingRouteDetails, onDismiss: completeRouteDetailsAction) {
            if let result = route.result {
                ExploreRouteDetails(
                    route: result, title: route.destination,
                    origin: routeStart?.name ?? "Current location",
                    edit: { closeRouteDetails(to: .edit) },
                    reports: { closeRouteDetails(to: .reports) },
                    start: {
                        showingRouteDetails = false
                        startHike()
                    }
                )
                .atlasPresentation(0.57, translucent: false)
            }
        }
        .sheet(isPresented: $showingRoutes) {
            ExploreRoutePlanner(
                resources: resources, initialStart: plannerStart, initialDestination: plannerDestination,
                editing: editingRoute, route: route, location: location
            ) { start, destination in
                routeStart = start
                routeEnd = destination
                if let result = route.result {
                    cameraRequest = ExploreCameraRequest(command: .route(result.points))
                }
            }
            .atlasPresentation(0.53)
        }
        .sheet(isPresented: $showingSearch) {
            ExplorePlaceSearch(index: resources.places) { place in
                selectedPlace = place
                cameraRequest = ExploreCameraRequest(command: .place(place))
                showingSearch = false
            }
            .atlasPresentation(0.39)
        }
    }

    private func closeRouteDetails(to action: RouteDetailsAction) {
        routeDetailsAction = action
        showingRouteDetails = false
    }

    private func completeRouteDetailsAction() {
        let action = routeDetailsAction
        routeDetailsAction = nil
        switch action {
        case .edit: editRoute()
        case .reports: reportDestination = .routeReports
        case nil: break
        }
    }

    private func editRoute() {
        plannerStart = routeStart
        plannerDestination = routeEnd
        editingRoute = true
        showingRoutes = true
    }

    private func openPlannerAfterPlaceDetails() {
        guard planAfterPlaceDetails else { return }
        planAfterPlaceDetails = false
        showingRoutes = true
    }

    private func mapHeading(_ resources: ExploreMapResources) -> some View {
        let manifest = resources.region.manifest
        let region = manifest.id == RilaRegion.id ? "Rila National Park" : manifest.name
        return VStack(alignment: .leading, spacing: 3) {
            if route.navigating {
                Text(route.destination).font(.subheadline.weight(.semibold)).foregroundStyle(AtlasStyle.muted)
                Text(hikeInstruction).font(.title2.weight(.semibold))
            } else if let selectedPlace, visiblePlaceID == selectedPlace.id {
                Text(region).font(.subheadline.weight(.semibold)).foregroundStyle(AtlasStyle.muted)
                Text(selectedPlace.name).font(.largeTitle.weight(.semibold))
            } else {
                Text(region).font(.title.weight(.semibold))
            }
        }
        .frame(maxWidth: route.navigating ? .infinity : nil, alignment: .leading)
        .padding(route.navigating ? 12 : 0)
        .foregroundStyle(AtlasStyle.ink)
        .background(route.navigating ? AtlasStyle.surface : .clear, in: RoundedRectangle(cornerRadius: 16))
        .accessibilityAddTraits(.isHeader)
    }

    private var planButton: some View {
        Button {
            plannerStart = nil
            plannerDestination = selectedPlace.flatMap { mapViewport.contains($0) ? $0 : nil }
            editingRoute = false
            showingRoutes = true
        } label: {
            Label("Plan a hike", systemImage: "point.topleft.down.to.point.bottomright.curvepath")
        }
        .buttonStyle(AtlasActionStyle(expanded: false))
        .fixedSize(horizontal: !typeSize.isAccessibilitySize, vertical: false)
    }

    private func mapTools(mapLoaded: Bool) -> some View {
        VStack(spacing: 0) {
            mapTool("Find a place", icon: "magnifyingglass") { showingSearch = true }
                .disabled(!mapLoaded)
            toolDivider
            mapTool("Offline maps", icon: "square.3.layers.3d") { showingOfflineMaps = true }
            toolDivider
            mapTool("My location", icon: "location", action: locateOnMap)
                .disabled(!mapLoaded)
            toolDivider
            mapTool("Settings", icon: "gearshape") { showingSettings = true }
        }
        .padding(.vertical, 2)
        .exploreGlass(in: RoundedRectangle(cornerRadius: 23))
    }

    private func mapTool(_ title: String, icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon)
                .labelStyle(.iconOnly)
                .foregroundStyle(AtlasStyle.ink)
                .frame(width: 48, height: 46)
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
            guard activeManifest?.contains(point) == true else {
                locationNotice = "Your location is outside this downloaded map."
                return
            }
            cameraRequest = ExploreCameraRequest(command: .location(point))
        } else {
            locating = true
            location.requestFix(for: .map)
            if let issue = location.issue { showLocationIssue(issue) }
        }
    }

    private func leavePointPicker() {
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

    private var selectedReportID: String? {
        if case .details(let report)? = reportDestination { return report.bundleID }
        return nil
    }

    private func showLocationIssue(_ issue: ExploreLocation.Issue) {
        locationNotice = issue == .denied ? "Location access is off. You can still search the map." : "Couldn’t get your location."
        locating = false
    }

    private func reportSharingPill(mapAvailable: Bool) -> some View {
        let reportsButton = Button(action: openReports) {
            pillLabel("Reports", icon: "text.bubble")
        }
        let nearbyButton = Button {
            if mapAvailable { showingNearby = true } else { needsMapForNearby = true }
        } label: {
            pillLabel(nearby.state == .running ? "Sharing" : "Nearby",
                      icon: "antenna.radiowaves.left.and.right")
        }
        .accessibilityHint("Opens nearby report sharing")
        return Group {
            if typeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 0) {
                    reportsButton
                    AtlasDivider().frame(width: 44).padding(.leading, 9)
                    nearbyButton
                }
            } else {
                HStack(spacing: 0) {
                    reportsButton
                    AtlasStyle.rule.frame(width: 1, height: 20).accessibilityHidden(true)
                    nearbyButton
                }
                .fixedSize(horizontal: true, vertical: false)
            }
        }
        .buttonStyle(.plain)
        .foregroundStyle(AtlasStyle.ink)
        .exploreGlass(in: RoundedRectangle(cornerRadius: 22))
    }

    private func pillLabel(_ title: String, icon: String) -> some View {
        Label(title, systemImage: icon)
            .font(.subheadline.weight(.semibold))
            .frame(minHeight: 44)
            .padding(.horizontal, 9)
            .contentShape(Rectangle())
    }

    private var hikeInstruction: String {
        if location.issue == .denied { return "Location access is off" }
        guard let fix = location.recentFix else { return "Waiting for your location" }
        if let point = MapPoint(coordinate: fix.coordinate), activeManifest?.contains(point) == false {
            return "You’re outside this downloaded map"
        }
        return route.turnInstruction ?? "Follow the trail shown on the map"
    }

    private var mapPickerControls: some View {
        mapControlPanel {
            Text(pickingNearbyArea ? "Choose a sharing area" : "Mark the report location")
                .font(.headline)
            Text(pickerNotice ?? (pickingNearbyArea
                ? "Tap a point or move the map to center a 5 km radius."
                : "Tap the observation or move it under the crosshair."))
                .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            mapActions {
                Button("Use map center") { pickCenterRequest = UUID() }
                    .buttonStyle(AtlasActionStyle(expanded: false))
                Button("Back", action: leavePointPicker)
                    .buttonStyle(.bordered)
                    .accessibilityLabel(pickingNearbyArea ? "Back to Nearby" : "Back to report")
            }
        }
    }

    @ViewBuilder
    private func routeControls(_ result: HikingRoute) -> some View {
        if route.navigating && !showingHikePanel {
            Button {
                showingHikePanel = true
            } label: {
                Label("Active hike", systemImage: "point.topleft.down.to.point.bottomright.curvepath")
            }
            .buttonStyle(AtlasActionStyle(expanded: false))
        } else {
            VStack(alignment: .leading, spacing: 8) {
                Capsule()
                    .fill(AtlasStyle.rule)
                    .frame(width: 34, height: 4)
                    .frame(maxWidth: .infinity)
                    .accessibilityHidden(true)
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(route.navigating ? "Active hike" : route.destination)
                            .font(.title2.weight(.semibold))
                            .accessibilityAddTraits(.isHeader)
                        if !route.navigating {
                            Text("From " + (routeStart?.name ?? "Current location"))
                                .font(.subheadline).foregroundStyle(AtlasStyle.muted)
                        }
                    }
                    Spacer(minLength: 0)
                    Button {
                        if route.navigating { showingHikePanel = false }
                        else { clearRoute() }
                    } label: {
                        Image(systemName: "xmark")
                            .frame(width: 44, height: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(route.navigating ? "Hide active hike panel" : "Clear route")
                }
                if !route.navigating {
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 14) { routeMetrics(result) }.fixedSize(horizontal: true, vertical: false)
                        VStack(alignment: .leading, spacing: 4) { routeMetrics(result) }
                    }
                    .font(.subheadline).monospacedDigit().foregroundStyle(AtlasStyle.muted)
                }
                Button {
                    reportDestination = .routeReports
                } label: {
                    HStack {
                        AtlasRow(title: "Reports along the route", icon: "text.bubble")
                        Image(systemName: "chevron.right").font(.caption).accessibilityHidden(true)
                    }
                }
                .buttonStyle(.plain)
                AtlasDivider()
                if route.navigating {
                    mapActions {
                        Button(followsHikePosition ? "Pause centering" : "Follow location") {
                            followsHikePosition.toggle()
                            centerOnHikePosition()
                        }
                        .buttonStyle(.bordered)
                        Button("End hike", role: .destructive) { confirmingEndHike = true }
                            .buttonStyle(.bordered)
                    }
                } else {
                    mapActions {
                        Button("Details") { showingRouteDetails = true }.buttonStyle(.bordered)
                        Button("Edit route", action: editRoute).buttonStyle(.bordered)
                    }
                    Button("Start hike", action: startHike).buttonStyle(AtlasActionStyle())
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .foregroundStyle(AtlasStyle.ink)
            .background(AtlasStyle.surface, in: RoundedRectangle(cornerRadius: 24))
        }
    }

    @ViewBuilder
    private func routeMetrics(_ result: HikingRoute) -> some View {
        let distance = result.distanceKm.formatted(.number.precision(.fractionLength(1)))
        Label("\(distance) km", systemImage: "point.topleft.down.to.point.bottomright.curvepath")
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("Distance, \(distance) kilometers")
            .accessibilityIdentifier("atlas.route.distance")
        let estimate = Duration.seconds(result.timeSeconds).formatted(.units(allowed: [.hours, .minutes], width: .abbreviated))
        Label("About \(estimate)", systemImage: "clock")
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("Estimated time, \(estimate)")
            .accessibilityIdentifier("atlas.route.estimate")
        if let climb = result.elevationGainMeters {
            Label("\(climb.formatted()) m up", systemImage: "arrow.up.right")
                .accessibilityLabel("Elevation gain, \(climb.formatted()) meters")
        }
    }

    private func mapControlPanel(@ViewBuilder content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 6, content: content)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .foregroundStyle(AtlasStyle.ink)
            .exploreGlass(in: RoundedRectangle(cornerRadius: 20))
    }

    private func mapActions(@ViewBuilder content: () -> some View) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 10, content: content).fixedSize(horizontal: true, vertical: false)
            VStack(alignment: .leading, spacing: 6, content: content)
        }
        .controlSize(.large)
    }

    private func stopHike() {
        route.stop()
        location.follow(false)
        if let result = route.result {
            cameraRequest = ExploreCameraRequest(command: .route(result.points))
        }
    }

    private func startHike() {
        route.start(using: location.recentFix)
        showingHikePanel = true
        followsHikePosition = true
        location.follow(true)
        centerOnHikePosition()
    }

    private func centerOnHikePosition() {
        guard followsHikePosition, let fix = location.recentFix,
              let point = MapPoint(coordinate: fix.coordinate),
              activeManifest?.contains(point) == true else { return }
        cameraRequest = ExploreCameraRequest(command: .location(point))
    }

    private func clearRoute() {
        route.clear()
        plannerStart = nil
        plannerDestination = nil
        routeStart = nil
        routeEnd = nil
        showingHikePanel = true
        location.follow(false)
    }

    private func missingMapPage(title: String, detail: String) -> some View {
        VStack(spacing: 0) {
            HStack {
                Spacer()
                mapTool("Settings", icon: "gearshape") { showingSettings = true }
                    .exploreGlass(in: Circle())
            }
            .padding(.horizontal, 20)
            GeometryReader { geometry in
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        Text(title)
                            .font(.largeTitle.weight(.semibold))
                            .accessibilityAddTraits(.isHeader)
                        Text(detail)
                            .foregroundStyle(AtlasStyle.muted)
                            .fixedSize(horizontal: false, vertical: true)
                        Button {
                            showingOfflineMaps = true
                        } label: {
                            Label("Browse offline maps", systemImage: "arrow.down.to.line")
                        }
                        .buttonStyle(AtlasActionStyle(expanded: false))
                    }
                    .frame(maxWidth: 400, alignment: .leading)
                    .padding(24)
                    .frame(maxWidth: .infinity, minHeight: geometry.size.height)
                }
            }
            reportSharingPill(mapAvailable: false)
                .padding(.vertical, 12)
        }
        .foregroundStyle(AtlasStyle.ink)
        .background(AtlasStyle.surface.ignoresSafeArea())
    }
}

private struct ExploreGlass<S: Shape>: ViewModifier {
    @AppStorage(AtlasAppearance.preferenceKey) private var appearance = AtlasAppearance.system
    let shape: S

    @ViewBuilder
    func body(content: Content) -> some View {
        if appearance == .outdoor {
            content.background(.background, in: shape)
                .overlay { shape.stroke(.primary, lineWidth: 2).allowsHitTesting(false) }
        } else {
            #if compiler(>=6.2)
            if #available(iOS 26.0, *) {
                content.glassEffect(.regular.interactive(), in: shape)
            } else {
                content.background(.regularMaterial, in: shape)
            }
            #else
            content.background(.regularMaterial, in: shape)
            #endif
        }
    }
}

private extension View {
    func exploreGlass<S: Shape>(in shape: S) -> some View {
        modifier(ExploreGlass(shape: shape))
    }
}

struct ExplorePlaceSearch: View {
    let index: PlaceIndex
    let select: (Place) -> Void

    @State private var query = ""
    @State private var results: [Place] = []
    @State private var resultsQuery: String?
    @FocusState private var searchFocused: Bool
    private var searchTerm: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        AtlasSheet("Find a place") {
            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass").accessibilityHidden(true)
                TextField("Search huts and summits", text: $query)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.search)
                    .focused($searchFocused)
                if !query.isEmpty {
                    Button { query = "" } label: {
                        Label("Clear search", systemImage: "xmark")
                            .labelStyle(.iconOnly)
                            .font(.subheadline)
                            .frame(width: 44, height: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 12)
            .frame(minHeight: 46)
            .background(AtlasStyle.subtle, in: RoundedRectangle(cornerRadius: 14))
            .overlay {
                RoundedRectangle(cornerRadius: 14)
                    .strokeBorder(searchFocused ? AtlasStyle.accent : AtlasStyle.rule, lineWidth: searchFocused ? 2 : 1)
                    .allowsHitTesting(false)
            }
            if !searchTerm.isEmpty, resultsQuery != searchTerm {
                ProgressView("Searching…")
            } else if results.isEmpty {
                Text(searchTerm.isEmpty ? "Try a hut, summit, or trailhead." : "No matching places. Try another name.")
                    .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            } else {
                LazyVStack(spacing: 0) {
                    ForEach(results, id: \.id) { place in
                        Button {
                            if resultsQuery == searchTerm { select(place) }
                        } label: {
                            AtlasRow(title: place.name, subtitle: Self.kindName(place.kind), icon: Self.kindIcon(place.kind))
                        }
                        .buttonStyle(.plain)
                        AtlasDivider()
                    }
                }
            }
        }
        .task(id: searchTerm) {
            let term = searchTerm
            guard !term.isEmpty else {
                results = []
                resultsQuery = nil
                return
            }
            do {
                try await Task.sleep(for: .milliseconds(120))
                let matches = await Task.detached { [index] in index.search(term) }.value
                try Task.checkCancellation()
                results = matches
                resultsQuery = term
            } catch {}
        }
    }

    private static func kindIcon(_ kind: String) -> String {
        switch kind {
        case "hut", "shelter": "house"
        case "peak": "mountain.2"
        default: "mappin"
        }
    }

    static func kindName(_ kind: String) -> String {
        switch kind {
        case "hut": "Hut"
        case "peak": "Summit"
        case "shelter": "Shelter"
        case "water": "Water"
        case "trailhead": "Trailhead"
        default: "Place"
        }
    }
}

private enum ExploreCameraCommand {
    case overview
    case place(Place)
    case location(MapPoint)
    case route([MapPoint])
    case zoom(Double)
}

private struct ExploreCameraRequest {
    let id = UUID()
    let command: ExploreCameraCommand
}

@MainActor
private final class ExploreMapViewport {
    weak var map: MLNMapView?

    func contains(_ place: Place) -> Bool {
        guard let map else { return false }
        let coordinate = MapPoint(latE7: place.latE7, lonE7: place.lonE7).coordinate
        return map.bounds.contains(map.convert(coordinate, toPointTo: map))
    }
}

private struct InteractiveRilaMap: UIViewRepresentable {
    let resources: ExploreMapResources
    let viewport: ExploreMapViewport
    let cameraRequest: ExploreCameraRequest?
    let route: HikingRoute?
    let routeID: UUID?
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
        let map = MLNMapView(frame: .zero, styleURL: resources.styleURL)
        viewport.map = map
        map.delegate = context.coordinator
        map.minimumZoomLevel = 8
        map.maximumZoomLevel = Double(resources.region.manifest.maxZoom) + 2
        map.maximumScreenBounds = regionBounds
        map.isPitchEnabled = false
        map.isRotateEnabled = false
        map.showsLogoView = false
        let trailArea = CLLocationCoordinate2D(latitude: 42.183, longitude: 23.3725)
        map.setCenter(trailArea, zoomLevel: 12.45, animated: false)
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
        context.coordinator.updatePosition(currentPosition, on: map)
        context.coordinator.updateReports(reports, on: map)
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
        case .place(let place):
            map.setCenter(
                CLLocationCoordinate2D(latitude: Double(place.latE7) / 1e7, longitude: Double(place.lonE7) / 1e7),
                zoomLevel: max(map.zoomLevel, 13.5),
                animated: !UIAccessibility.isReduceMotionEnabled
            )
        case .location(let point):
            guard resources.region.manifest.contains(point) else { return }
            map.setCenter(point.coordinate, zoomLevel: max(map.zoomLevel, 14),
                          animated: !UIAccessibility.isReduceMotionEnabled)
        case .route(let points):
            if let south = points.map(\.latE7).min(), let north = points.map(\.latE7).max(),
               let west = points.map(\.lonE7).min(), let east = points.map(\.lonE7).max(),
               south != north || west != east {
                map.setVisibleCoordinateBounds(
                    MLNCoordinateBounds(sw: MapPoint(latE7: south, lonE7: west).coordinate,
                                        ne: MapPoint(latE7: north, lonE7: east).coordinate),
                    edgePadding: UIEdgeInsets(top: 76, left: 30, bottom: 186, right: 30),
                    animated: !UIAccessibility.isReduceMotionEnabled, completionHandler: nil
                )
            }
        case .zoom(let step): map.zoomLevel += step
        }
    }

    private var regionBounds: MLNCoordinateBounds {
        let bounds = resources.region.manifest.boundsE7.map { Double($0) / 1e7 }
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
        var cameraRequestID: UUID?
        var centerRequestID: UUID?
        private var renderedRouteID: UUID?
        private var line: MLNPolyline?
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
            guard var coordinates = route?.points.map(\.coordinate), coordinates.count >= 2 else { return }
            let overlay = MLNPolyline(coordinates: &coordinates, count: UInt(coordinates.count))
            line = overlay
            map.addAnnotation(overlay)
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

            let layers: Set<String> = ["huts", "peaks", "settlements", "water-names"]
            let features = map.visibleFeatures(at: pixel, styleLayerIdentifiers: layers)
                + map.visibleFeatures(in: box, styleLayerIdentifiers: layers)
            for case let feature as MLNPointFeature in features {
                guard let point = MapPoint(coordinate: feature.coordinate),
                      resources.region.manifest.contains(point),
                      let name = ["name:bg", "name:latin", "name:en", "name"].lazy
                        .compactMap({ feature.attribute(forKey: $0) as? String })
                        .first(where: { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }) else { continue }
                let coordinate = CLLocation(latitude: feature.coordinate.latitude, longitude: feature.coordinate.longitude)
                var nearest: Place?
                var nearestDistance: CLLocationDistance = 100
                for place in resources.places.search(name, limit: 12) {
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
            updatePlaceVisibility(on: mapView)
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
            UIColor(red: 0, green: 107 / 255, blue: 133 / 255, alpha: 1)
        }

        func mapView(_ mapView: MLNMapView, lineWidthForPolylineAnnotation annotation: MLNPolyline) -> CGFloat {
            5
        }

        func mapView(_ mapView: MLNMapView, imageFor annotation: any MLNAnnotation) -> MLNAnnotationImage? {
            guard let point = annotation as? MLNPointAnnotation else { return nil }
            let isLocation = point === locationMarker
            guard isLocation || visibleReports[ObjectIdentifier(point)] != nil else { return nil }
            let reuseID = isLocation ? "user-position" : "trail-report"
            if let image = mapView.dequeueReusableAnnotationImage(withIdentifier: reuseID) { return image }
            let image = UIGraphicsImageRenderer(size: CGSize(width: 24, height: 24)).image { context in
                context.cgContext.setFillColor(UIColor.white.cgColor)
                context.cgContext.fillEllipse(in: CGRect(x: 1, y: 1, width: 22, height: 22))
                let reportColor = UIColor(red: 136 / 255, green: 72 / 255, blue: 42 / 255, alpha: 1)
                context.cgContext.setFillColor((isLocation ? UIColor.systemBlue : reportColor).cgColor)
                context.cgContext.fillEllipse(in: CGRect(x: 4, y: 4, width: 16, height: 16))
                if !isLocation {
                    context.cgContext.setFillColor(UIColor.white.cgColor)
                    context.cgContext.fill(CGRect(x: 8, y: 9, width: 8, height: 2))
                    context.cgContext.fill(CGRect(x: 8, y: 13, width: 6, height: 2))
                }
            }
            return MLNAnnotationImage(image: image, reuseIdentifier: reuseID)
        }

        func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
            let configuration = UIImage.SymbolConfiguration(pointSize: 13, weight: .semibold)
            for (name, symbol) in [("trailmesh-hut", "house.fill"), ("trailmesh-peak", "mountain.2.fill")] {
                if let icon = UIImage(systemName: symbol, withConfiguration: configuration) {
                    style.setImage(icon.withTintColor(.black, renderingMode: .alwaysOriginal), forName: name)
                }
            }
        }

        func mapViewDidFinishLoadingMap(_ mapView: MLNMapView) {
            updatePlaceVisibility(on: mapView)
            DispatchQueue.main.async { self.onLoaded() }
        }

        func mapViewDidFailLoadingMap(_ mapView: MLNMapView, withError error: Error) {
            DispatchQueue.main.async { self.onFailure() }
        }
    }
}
