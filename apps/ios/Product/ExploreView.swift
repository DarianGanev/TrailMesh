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
    @State private var plannerStops: [Place] = []
    @State private var draftMarkers: [Place] = []
    @State private var namingPlan: SavedPlan?
    @State private var showLibraryAfterNaming = false
    @State private var routeName = ""
    @AppStorage("savedRouteTitles") private var routeTitles = Data()
    @State private var routeStops: [Place] = []
    @State private var routeStart: Place?
    @State private var routeEnd: Place?
    @State private var editingRoute = false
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
    @State private var searchSelection: Place?
    @AppStorage("savedPlaces") private var savedPlaces = ""
    @AppStorage("savedRoute") private var savedRoute = ""
    @State private var savedGrade: Int?
    @State private var savedSelection: Place?
    @State private var showingLayers = false
    @State private var showingSaved = false
    @State private var searchAfterSaved = false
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
                        title: model.hasOtherMaps ? "Choose an offline map" : "No maps downloaded",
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
                        Task { await reports.page(in: reportCoverage) }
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
            .sheet(isPresented: $confirmingEndHike) {
                AtlasSheet(title: "End this hike?", back: { confirmingEndHike = false }) {
                    Text("Your route will stay available on the map.").foregroundStyle(AtlasStyle.muted)
                } footer: {
                    AtlasFooter {
                        HStack(spacing: 12) {
                            Button("Keep hiking") { confirmingEndHike = false }.buttonStyle(AtlasActionStyle())
                            Button(role: .destructive) {
                                confirmingEndHike = false
                                stopHike()
                            } label: {
                                Text("End hike").frame(maxWidth: .infinity)
                            }.buttonStyle(CairnSecondaryAction(danger: true))
                        }
                    }
                }
                .atlasPresentation(0.30)
            }
            .sheet(isPresented: $showingLayers) {
                CairnLayers()
                    .presentationCornerRadius(30)
                    .presentationBackground(AtlasStyle.surface)
                    .presentationBackgroundInteraction(.enabled)
                    .presentationDragIndicator(.hidden)
                    .presentationDetents([.height(276), .large])
            }
            .sheet(isPresented: $showingOfflineMaps) {
                AtlasOfflineMaps(model: model, showOnMap: showRegionOnMap, hiking: route.navigating).atlasPresentation(0.42)
            }
            .sheet(isPresented: $showingSettings, onDismiss: completeSettingsAction) {
                AtlasSettings(appearance: $appearance, model: model, location: location,
                              openWalkthrough: {
                                  replayAfterSettings = true
                                  showingSettings = false
                              }, openReports: {
                                  openReportsAfterSettings = true
                                  showingSettings = false
                              }, showRegion: showRegionOnMap, hiking: route.navigating, openDiagnostics: settingsDiagnosticsAction)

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

    private func covered(_ point: MapPoint) -> Bool {
        guard case .ready(let resources) = model.state else { return false }
        return resources.contains(point)
    }

    private var reportCoverage: DownloadedCoverage? {
        if case .ready(let resources) = model.state { return resources.coverage }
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
            let coverage = reportCoverage
            let compose: (() -> Void)? = coverage.map { _ in
                {
                    reportDraft = ExploreReportDraft()
                    reportDestination = .compose
                }
            }
            let showOnMap: ((StoredReport) -> Void)? = coverage.map { _ in
                { report in showReportOnMap(report) }
            }
            ExploreReportsList(entries: reports, coverage: coverage, compose: compose, onMap: showOnMap) {
                markerRevision = UUID()
            }
            .atlasPresentation(0.56)
        case .compose:
            if let coverage = reportCoverage {
                ExploreReportComposer(form: reportDraft, reports: reports, location: location, coverage: coverage) {
                    reportDestination = nil
                    pickerNotice = nil
                    pickingReportLocation = true
                } saved: { point in
                    reportDestination = nil
                    reportNotice = "Report saved on this phone."
                    centerMap(on: point)
                    markerRevision = UUID()
                } refreshMarkers: {
                    markerRevision = UUID()
                }
                .atlasPresentation(0.74, fit: false)
            }
        case .details(let report):
            ExploreReportDetails(report: report).atlasPresentation(0.53)
        case .routeReports:
            if let coverage = reportCoverage, let result = route.result {
                ExploreScopedReports(
                    title: "Reports along the route", coverage: coverage,
                    context: (try? result.reportRelevance()).map { RelevanceContext(route: $0) },
                    receiptRevision: nearby.receiptRevision,
                    onMap: showReportOnMap
                )
                .atlasPresentation(0.53)
            }
        }
    }

    private func showReportOnMap(_ report: StoredReport) {
        reportDestination = nil
        showingPlaceDetails = false
        if route.navigating { followsHikePosition = false }
        let point = MapPoint(latE7: report.latitude, lonE7: report.longitude)
        centerMap(on: point)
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
        let showingPreferences = showingLayers || showingSettings || showingRoutes || confirmingEndHike
        return ZStack {
            GeometryReader { proxy in
                InteractiveRilaMap(
                    initialSize: proxy.size,
                    resources: resources, viewport: mapViewport, cameraRequest: cameraRequest,
                    route: route.result, routeID: route.geometryID,
                    stops: (showingRoutes ? draftMarkers : routeStops).map { MapPoint(latE7: $0.latE7, lonE7: $0.lonE7) },
                    currentPosition: location.recentFix.flatMap { MapPoint(coordinate: $0.coordinate) },
                    reports: reports.mapReports(in: resources.coverage, at: reportClock),
                    selectedReportID: selectedReportID,
                    pickingReportLocation: pickingMapPoint,
                    pickCenterRequest: pickCenterRequest,
                    selectedPlace: selectedPlace,
                    onPlaceVisibility: { visiblePlaceID = $0 },
                    onPlace: { place in
                        guard initialMapCheckComplete, mapLoaded, !pickingMapPoint,
                              !showingRoutes, reportDestination == nil else { return }
                        openPlace(place)
                    },
                    onReport: { reportDestination = .details($0) },
                    onPickReportLocation: { point in
                        guard pickingMapPoint else { return }
                        guard resources.contains(point) else {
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
                .overlay {
                    if pickingMapPoint && mapLoaded {
                        Image(systemName: "mappin.circle")
                            .font(.title.weight(.semibold))
                            .foregroundStyle(AtlasStyle.accent)
                            .frame(width: 44, height: 44)
                            .background(AtlasStyle.surface, in: Circle())
                            .allowsHitTesting(false)
                            .accessibilityHidden(true)
                    }
                }
            }
            .ignoresSafeArea()
        }
        .overlay(alignment: .top) {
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
        .overlay(alignment: .topTrailing) {
            if !showingPreferences && !pickingMapPoint && !showingPlaceDetails && route.result == nil {
                mapTool("Settings", icon: "slider.horizontal.3") { showingSettings = true }
                    .exploreGlass(in: Circle())
                    .padding(.trailing, 16)
                    .padding(.top, 4)
            }
        }
        .overlay(alignment: .bottom) {
            VStack(alignment: .leading, spacing: 10) {
                if !showingPreferences && !pickingMapPoint && route.result != nil && (!route.navigating || showingHikePanel) {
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
                    if route.navigating && !showingHikePanel {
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
        .ignoresSafeArea(.container, edges: .bottom)
        .task(id: MarkerRefresh(styleURL: resources.styleURL, revision: markerRevision,
                                foreground: scenePhase != .background)) {
            guard scenePhase != .background else { return }
            await reports.refreshMapReports(in: resources.coverage)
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
                if case .list? = reportDestination { await reports.page(in: resources.coverage) }
            } catch {}
        }
        .sheet(isPresented: $showingNearby) {
            FieldNearbyView(nearby: nearby, route: route.result) {
                showingNearby = false
                pickerNotice = nil
                pickingNearbyArea = true
            }
            .atlasPresentation(0.59)
        }
        .onChange(of: showingHikePanel) { _, _ in
            if route.navigating { centerOnHikePosition() }
        }
        .onChange(of: location.fix) { _, fix in
            route.updateGuidance(using: location.recentFix)
            guard !pickingMapPoint, locating || (route.navigating && followsHikePosition),
                  let fix, location.recentFix != nil,
                  let point = MapPoint(coordinate: fix.coordinate) else { return }
            if resources.contains(point) {
                centerMap(on: point)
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
                    place: place, coverage: resources.coverage,
                    facts: resources.details[place.id].flatMap { $0.kind == place.kind ? $0 : nil },
                    distance: location.recentFix.map {
                        $0.distance(from: CLLocation(latitude: Double(place.latE7) / 1e7, longitude: Double(place.lonE7) / 1e7))
                    },
                    canPlan: !route.navigating,
                    reportCount: nearbyCount(place, resources),
                    showOnMap: {
                        showingPlaceDetails = false
                        cameraRequest = ExploreCameraRequest(command: .place(place))
                    },
                    receiptRevision: nearby.receiptRevision,
                    plan: {
                        editingRoute = false
                        plannerStart = nil
                        plannerStops = []
                        plannerDestination = place
                        planAfterPlaceDetails = true
                        showingPlaceDetails = false
                    },
                    showReportOnMap: showReportOnMap
                )
                .atlasPresentation(0.65, interactiveMap: true)
            }
        }
        .allowsHitTesting(!showingRoutes)
        .accessibilityHidden(showingRoutes)
        .sheet(isPresented: $showingRoutes, onDismiss: {
            savedGrade = nil
            draftMarkers = []
        }) {
            ExploreRoutePlanner(
                resources: resources, initialStart: plannerStart, initialStops: plannerStops,
                initialDestination: plannerDestination, initialGrade: savedGrade,
                editing: editingRoute, route: route, location: location,
                reopen: savedGrade != nil, markStops: { stops, points in
                    draftMarkers = stops
                    if points.count > 1 { cameraRequest = ExploreCameraRequest(command: .route(points)) }
                }
            ) { start, stops, destination in
                routeStart = start
                routeStops = stops
                routeEnd = destination
                if let result = route.result {
                    cameraRequest = ExploreCameraRequest(command: .route(result.points))
                }
            }
            .atlasPresentation(0.48, interactiveMap: true)
        }
        .sheet(item: $namingPlan, onDismiss: {
            if showLibraryAfterNaming {
                showLibraryAfterNaming = false
                showingSaved = true
            }
        }) { plan in
            nameSheet(plan).atlasPresentation(0.33)
        }
        .sheet(isPresented: $showingSaved, onDismiss: {
            if savedGrade != nil { showingRoutes = true }
            else if let place = savedSelection {
                savedSelection = nil
                openPlace(place)
            } else if searchAfterSaved {
                searchAfterSaved = false
                showingSearch = true
            }
        }) {
            savedSheet(resources)
        }
        .sheet(isPresented: $showingSearch, onDismiss: {
            if let place = searchSelection {
                searchSelection = nil
                openPlace(place)
            }
        }) {
            ExplorePlaceSearch(index: resources.places) { place in
                searchSelection = place
                showingSearch = false
            }
            .atlasPresentation(0.86, fit: false)
        }
    }

    private func editRoute() {
        plannerStart = routeStart
        plannerStops = routeStops
        plannerDestination = routeEnd
        editingRoute = true
        showingRoutes = true
    }

    private func openPlace(_ place: Place) {
        selectedPlace = place
        cameraRequest = ExploreCameraRequest(command: .detail(place))
        showingPlaceDetails = true
    }

    private func nearbyCount(_ place: Place, _ resources: ExploreMapResources) -> Int {
        let center = CLLocation(latitude: Double(place.latE7) / 1e7, longitude: Double(place.lonE7) / 1e7)
        return reports.mapReports(in: resources.coverage, at: reportClock).filter {
            center.distance(from: CLLocation(latitude: Double($0.latitude) / 1e7, longitude: Double($0.longitude) / 1e7)) <= 1000
        }.count
    }

    private var bookmarks: Set<String> { Set(savedPlaces.split(separator: "|").map(String.init)) }

    private var titles: [String: String] {
        (try? JSONDecoder().decode([String: String].self, from: routeTitles)) ?? [:]
    }

    private func planTitle(_ plan: SavedPlan, end: Place?, stops: [Place]) -> String {
        if let name = titles[plan.id] { return name }
        if plan.origin == plan.destination, let first = stops.first {
            return first.displayName + (stops.count == 1 ? " out and back" : " return")
        }
        return end?.displayName ?? "Saved route"
    }

    private func nameSheet(_ plan: SavedPlan) -> some View {
        let saved = SavedPlan.read(savedRoute).contains(plan)
        return AtlasSheet(title: "Name this hike", back: { namingPlan = nil }) {
            TextField("Route name", text: $routeName)
                .padding(14).background(AtlasStyle.subtle, in: RoundedRectangle(cornerRadius: 14))
            if saved {
                Button("Remove saved route", role: .destructive) {
                    var names = titles
                    names.removeValue(forKey: plan.id)
                    routeTitles = (try? JSONEncoder().encode(names)) ?? routeTitles
                    savedRoute = plan.toggled(in: savedRoute)
                    namingPlan = nil
                }
            }
        } footer: {
            AtlasFooter {
                Button("Save route") {
                    let name = routeName.trimmingCharacters(in: .whitespacesAndNewlines)
                    var names = titles
                    names[plan.id] = name.isEmpty ? nil : String(name.prefix(42))
                    routeTitles = (try? JSONEncoder().encode(names)) ?? routeTitles
                    let others = SavedPlan.read(savedRoute).filter { $0 != plan }
                    savedRoute = ([plan] + others).map(\.id).joined(separator: "\n")
                    showLibraryAfterNaming = true
                    namingPlan = nil
                }.buttonStyle(AtlasActionStyle())
            }
        }
    }

    private var routeOriginSummary: String {
        let start = routeStart?.displayName ?? "Current location"
        return ([start] + routeStops.map(\.displayName) + [routeEnd?.displayName ?? route.destination]).joined(separator: " → ")
    }

    private var previewNavigation: some View {
        HStack {
            Spacer()
            mapTool("Settings", icon: "slider.horizontal.3") { showingSettings = true }
                .exploreGlass(in: Circle())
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

    private func savedPlanRow(_ plan: SavedPlan, resources: ExploreMapResources) -> some View {
        func resolve(_ id: String) -> Place? {
            if let place = resources.places.places.first(where: { $0.id == id }) { return place }
            let parts = id.split(separator: ":")
            guard parts.count == 3, parts[0] == "map", let lat = Int64(parts[1]), let lon = Int64(parts[2]) else { return nil }
            let point = MapPoint(latE7: lat, lonE7: lon)
            guard resources.contains(point) else { return nil }
            return Place(mapSymbol: "Map point", at: point)
        }
        let start = plan.origin.flatMap { resolve($0) }
        let stops = plan.stops.compactMap { resolve($0) }
        let end = resolve(plan.destination)
        let missing = end == nil || (plan.origin != nil && start == nil) || stops.count != plan.stops.count
        let count = stops.isEmpty ? "" : " · \(stops.count) " + (stops.count == 1 ? "stop" : "stops")
        let summary = missing ? "Download the missing map to reopen" :
            "From \(start?.displayName ?? "Current location") · Grade \(plan.grade)\(count)"
        return Button {
            plannerStart = start
            plannerStops = stops
            plannerDestination = end
            editingRoute = false
            savedGrade = plan.grade
            showingSaved = false
        } label: {
            HStack {
                AtlasRow(title: planTitle(plan, end: end, stops: stops),
                         subtitle: route.navigating ? "End your hike to reopen" : summary,
                         icon: "point.topleft.down.to.point.bottomright.curvepath")
                if !missing && !route.navigating {
                    Image(systemName: "chevron.right").font(.caption).foregroundStyle(AtlasStyle.accent)
                }
            }
        }
        .buttonStyle(.plain)
        .disabled(route.navigating || missing)
    }

    private func savedSheet(_ resources: ExploreMapResources) -> some View {
        let ids = bookmarks
        let saved = resources.places.places.filter { ids.contains($0.id) }
        let plans = SavedPlan.read(savedRoute)
        return AtlasSheet(title: "Saved") {
            if !plans.isEmpty { Text("Routes").font(.headline) }
            ForEach(plans) { plan in
                savedPlanRow(plan, resources: resources)
            }
            if saved.isEmpty && plans.isEmpty {
                Text("Use the bookmark on a place or route to find it here.").foregroundStyle(AtlasStyle.muted)
            }
            if !saved.isEmpty { Text("Places").font(.headline) }
            ForEach(saved, id: \.id) { place in
                Button {
                    savedSelection = place
                    showingSaved = false
                } label: {
                    HStack {
                        let hut = place.id == ExplorePlaceDetails.hutID
                        if hut || place.id == ExplorePlaceDetails.summitID {
                            Image(hut ? "HutMalyovitsaAutumn" : "MalyovitsaPeak")
                                .resizable().scaledToFill()
                                .frame(width: 48, height: 48)
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                                .accessibilityHidden(true)
                            AtlasRow(title: place.displayName, subtitle: hut ? "1,976 m" : "2,729 m")
                        } else {
                            AtlasRow(title: place.displayName, icon: place.kind == "hut" ? "house" : "mountain.2")
                        }
                        Image(systemName: "chevron.right").font(.caption)
                    }
                }
                .buttonStyle(.plain)
                .accessibilityLabel(place.displayName)
            }
        } footer: {
            AtlasFooter {
                Button {
                    searchAfterSaved = true
                    showingSaved = false
                } label: {
                    Text("Find a place").frame(maxWidth: .infinity)
                }.buttonStyle(CairnSecondaryAction())
                    .accessibilityIdentifier("saved.search")
            }
        }
        .atlasPresentation(0.49)
    }

    private func openPlannerAfterPlaceDetails() {
        guard planAfterPlaceDetails else { return }
        planAfterPlaceDetails = false
        showingRoutes = true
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
            mapTool("Settings", icon: "slider.horizontal.3") { showingSettings = true }
                .exploreGlass(in: Circle())
        }
        .padding(.horizontal, 16)
        .padding(.top, 4)
    }

    private func mapHeading(_ resources: ExploreMapResources) -> some View {
        let manifest = resources.region.manifest
        let region = manifest.id == RilaRegion.id ? "Rila" : manifest.name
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
                VStack(alignment: .leading, spacing: 8) { planButton; search }
            }
            .disabled(!mapLoaded)
            Spacer(minLength: 0)
            mapTools(mapLoaded: mapLoaded)
        }
    }

    private var mapTabs: some View {
        HStack(spacing: 0) {
            mapTab("Map", "map", selected: true) { selectedPlace = nil }
            mapTab("Reports", "message", action: openReports)
            mapTab(nearby.state == .running ? "Sharing" : "Nearby", "antenna.radiowaves.left.and.right") {
                showingNearby = true
            }
            mapTab("Saved", "bookmark") { showingSaved = true }
        }
        .padding(4)
        .exploreGlass(in: Capsule())
    }

    private func mapTab(_ title: String, _ symbol: String, selected: Bool = false,
                        action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: symbol).font(.system(size: 18))
                Text(title).font(.caption.weight(.medium)).lineLimit(1).minimumScaleFactor(0.75)
            }
            .frame(maxWidth: .infinity, minHeight: 52)
            .contentShape(Rectangle())
            .foregroundStyle(selected ? AtlasStyle.accent : AtlasStyle.ink)
            .background(selected ? AtlasStyle.subtle : .clear, in: Capsule())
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
                mapTool("Fit route", icon: "viewfinder") {
                    cameraRequest = ExploreCameraRequest(command: .route(result.points))
                }
                toolDivider
            }
            mapTool("My location", icon: "scope", action: locateOnMap)
                .disabled(!mapLoaded)
        }
        .padding(.vertical, 2)
        .exploreGlass(in: RoundedRectangle(cornerRadius: 23))
    }

    private func mapTool(_ title: String, icon: String, action: @escaping () -> Void) -> some View {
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
            guard covered(point) else {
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

    private func routeControls(_ result: HikingRoute) -> some View {
        VStack(spacing: 0) {
            ViewThatFits(in: .vertical) {
                routeSummary(result).fixedSize(horizontal: false, vertical: true)
                ScrollView { routeSummary(result) }
            }
            routeButtons
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 20)
        .foregroundStyle(AtlasStyle.ink)
        .background(AtlasStyle.surface, in: RoundedRectangle(cornerRadius: 30))
        .shadow(color: .black.opacity(0.08), radius: 12, y: 3)
    }

    private func routeSummary(_ result: HikingRoute) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 10) {
                if route.navigating {
                    Text("Active hike").font(.title2.bold())
                    Spacer()
                    mapTool("Hide active hike panel", icon: "xmark") { showingHikePanel = false }
                        .background(AtlasStyle.subtle, in: Circle())
                } else if let end = routeEnd {
                    let plan = SavedPlan(origin: routeStart?.id, stops: routeStops.map(\.id),
                                         destination: end.id, grade: route.maximumTrailGrade)
                    let saved = SavedPlan.read(savedRoute).contains(plan)
                    let title = planTitle(plan, end: end, stops: routeStops)
                    mapTool("Clear route", icon: "chevron.left") { clearRoute() }
                        .background(AtlasStyle.subtle, in: Circle())
                    Text(title).font(.title2.bold()).tracking(-0.7)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    mapTool(saved ? "Rename route" : "Save route", icon: saved ? "bookmark.fill" : "bookmark") {
                        routeName = title
                        namingPlan = plan
                    }.background(AtlasStyle.subtle, in: Circle())
                }
            }
            if !route.navigating {
                Text(routeOriginSummary).font(.subheadline).foregroundStyle(AtlasStyle.muted).padding(.top, 8)
            }
            routeMetrics(result).padding(.vertical, route.navigating ? 13 : 16)
            if !route.navigating {
                let suffix = result.elevationMeters.count > 1 ? "" : " · Elevation profile unavailable"
                Text("Grade limit \(route.maximumTrailGrade)\(suffix)").font(.subheadline)
                    .foregroundStyle(AtlasStyle.muted).padding(.bottom, 10)
                if result.elevationMeters.count > 1 {
                    CairnProfile(route: result, hiking: false, remaining: nil)
                        .id(route.geometryID)
                        .padding(.bottom, 10)
                }
            }
            AtlasDivider()
            let current = reportCoverage.map { reports.mapReports(in: $0, at: reportClock) } ?? []
            CairnRouteReports(route: result, reports: current, hiking: route.navigating) {
                reportDestination = .routeReports
            }
            .id(route.geometryID)
        }
        .padding(.bottom, route.navigating ? 12 : 6)
    }

    @ViewBuilder private var routeButtons: some View {
        if route.navigating {
            HStack(spacing: 12) {
                Button(followsHikePosition ? "Pause centering" : "Follow location") {
                    followsHikePosition.toggle()
                    centerOnHikePosition()
                }.buttonStyle(AtlasActionStyle())
                Button(role: .destructive) { confirmingEndHike = true } label: {
                    Text("End hike").frame(maxWidth: .infinity)
                }
                    .buttonStyle(CairnSecondaryAction(danger: true))
            }
        } else {
            HStack(spacing: 12) {
                Button(action: editRoute) {
                    Text("Edit route").frame(maxWidth: .infinity)
                }.buttonStyle(CairnSecondaryAction())
                Button(action: startHike) {
                    Label("Start hike", systemImage: "location")
                }.buttonStyle(AtlasActionStyle())
            }
        }
    }

    private func durationText(_ seconds: Double) -> String {
        let minutes = max(1, Int((seconds / 60).rounded()))
        return minutes < 60 ? "\(minutes) min" : String(format: "%dh %02dm", minutes / 60, minutes % 60)
    }

    private func routeMetrics(_ result: HikingRoute) -> some View {
        HStack(spacing: 12) {
            if route.navigating {
                metric("Remaining", kilometres(route.remainingKm))
                metricRule
                let remaining = route.remainingKm.map { $0 / max(result.distanceKm, 0.001) * result.timeSeconds }
                metric("Est. time", remaining.map { durationText($0) } ?? "—")
                metricRule
                let altitude = location.recentFix.flatMap { $0.verticalAccuracy >= 0 ? Int($0.altitude.rounded()) : nil }
                metric("Elevation", altitude.map { "\($0.formatted()) m" } ?? "—")
            } else {
                metric("Distance", kilometres(result.distanceKm))
                    .accessibilityIdentifier("atlas.route.distance")
                metricRule
                metric("Est. time", durationText(result.timeSeconds)).accessibilityIdentifier("atlas.route.estimate")
                metricRule
                let down = (result.elevationLossMeters ?? 0) > (result.elevationGainMeters ?? 0)
                let change = down ? result.elevationLossMeters : result.elevationGainMeters
                metric(down ? "Descent" : "Ascent", change.map { "\($0.formatted()) m" } ?? "—")
            }
        }
    }

    private func kilometres(_ distance: Double?) -> String {
        guard let distance else { return "—" }
        return distance.formatted(.number.precision(.fractionLength(1))) + " km"
    }

    private var metricRule: some View {
        AtlasStyle.rule.frame(width: 1, height: 50)
    }

    private func metricText(_ value: String) -> AttributedString {
        var result = AttributedString(value)
        if !route.navigating {
            for unit in ["km", "min", "h", "m"] {
                if let range = result.range(of: unit) {
                    result[range].font = Font.body.weight(.semibold)
                }
            }
        }
        return result
    }

    private func metric(_ title: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(metricText(value))
                .font(route.navigating ? .title2.bold() : .title.bold())
                .lineLimit(1).minimumScaleFactor(0.62)
            Text(title).font(.footnote).foregroundStyle(AtlasStyle.muted)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    private func mapControlPanel(@ViewBuilder content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 6, content: content)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .foregroundStyle(AtlasStyle.ink)
            .background(AtlasStyle.surface, in: RoundedRectangle(cornerRadius: 30))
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

    private func centerMap(on point: MapPoint) {
        let panelVisible = route.result != nil && (!route.navigating || showingHikePanel)
        cameraRequest = ExploreCameraRequest(command: .location(point, abovePanel: panelVisible))
    }

    private func centerOnHikePosition() {
        guard followsHikePosition, let fix = location.recentFix,
              let point = MapPoint(coordinate: fix.coordinate),
              covered(point) else { return }
        centerMap(on: point)
    }

    private func clearRoute() {
        route.clear()
        plannerStart = nil
        plannerStops = []
        plannerDestination = nil
        routeStart = nil
        routeStops = []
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
            HStack(spacing: 0) {
                mapTab("Reports", "message", action: openReports)
                mapTab(nearby.state == .running ? "Sharing" : "Nearby", "antenna.radiowaves.left.and.right") {
                    needsMapForNearby = true
                }
            }
            .padding(4)
            .exploreGlass(in: Capsule())
            .padding(12)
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

extension View {
    func exploreGlass<S: Shape>(in shape: S) -> some View {
        modifier(ExploreGlass(shape: shape))
    }
}

struct ExplorePlaceSearch: View {
    let index: PlaceIndex
    var useCurrentLocation: (() -> Void)? = nil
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
            if let useCurrentLocation, searchTerm.isEmpty {
                Button(action: useCurrentLocation) {
                    AtlasRow(title: "Use current location", icon: "location")
                }
                .buttonStyle(.plain)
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
                            HStack {
                                AtlasRow(title: place.displayName, subtitle: place.displayName == place.name ? Self.kindName(place.kind) : place.name,
                                         icon: Self.kindIcon(place.kind))
                                Image(systemName: "chevron.right")
                                    .font(.caption).foregroundStyle(AtlasStyle.muted)
                                    .accessibilityHidden(true)
                            }
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(place.name)
                        AtlasDivider()
                    }
                }
            }
        }
        .task(id: searchTerm) {
            let term = searchTerm
            guard !term.isEmpty else {
                let featured = ["way/91744897", "node/274078291"]
                let first = featured.compactMap { id in index.places.first { $0.id == id } }
                results = first + Array(index.places.lazy.filter {
                    !featured.contains($0.id) && ["hut", "peak"].contains($0.kind)
                }.prefix(10))
                resultsQuery = term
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
    case detail(Place)
    case location(MapPoint, abovePanel: Bool)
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
    @AppStorage("showTerrain") private var terrain = true
    @AppStorage("showPeaks") private var peaks = true
    @AppStorage("showReports") private var showReports = true
    let initialSize: CGSize
    let resources: ExploreMapResources
    let viewport: ExploreMapViewport
    let cameraRequest: ExploreCameraRequest?
    let route: HikingRoute?
    let routeID: UUID?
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
        let map = MLNMapView(frame: .zero, styleURL: resources.styleURL)
        viewport.map = map
        map.delegate = context.coordinator
        map.minimumZoomLevel = 8
        map.maximumZoomLevel = Double(resources.region.manifest.maxZoom) + 2
        map.maximumScreenBounds = regionBounds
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
        context.coordinator.updateStops(stops, on: map)
        context.coordinator.updatePosition(currentPosition, on: map)
        context.coordinator.updateReports(showReports ? reports : [], on: map)
        for id in resources.layerIDs(["mountain-relief", "malyovitsa-contours", "peaks", "peak-caption"]) {
            let enabled = id.hasPrefix("peak") ? peaks : terrain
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
            guard resources.contains(point) else { return }
            map.setCenter(point.coordinate, zoomLevel: max(map.zoomLevel, 14),
                          animated: !abovePanel && !UIAccessibility.isReduceMotionEnabled)
            if abovePanel {
                // Place the fix in the visible map between the top controls and the route panel.
                let anchor = CGPoint(x: map.bounds.midX, y: map.bounds.height * 0.71)
                map.setCenter(map.convert(anchor, toCoordinateFrom: map), animated: false)
            }
        case .route(let points):
            if let south = points.map(\.latE7).min(), let north = points.map(\.latE7).max(),
               let west = points.map(\.lonE7).min(), let east = points.map(\.lonE7).max(),
               south != north || west != east {
                map.setVisibleCoordinateBounds(
                    MLNCoordinateBounds(sw: MapPoint(latE7: south, lonE7: west).coordinate,
                                        ne: MapPoint(latE7: north, lonE7: east).coordinate),
                    edgePadding: UIEdgeInsets(top: 112, left: 40, bottom: min(490, map.bounds.height * 0.56), right: 68),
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
            UIColor(red: 22 / 255, green: 78 / 255, blue: 199 / 255, alpha: 1)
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
            updatePlaceVisibility(on: mapView)
            DispatchQueue.main.async { self.onLoaded() }
        }

        func mapViewDidFailLoadingMap(_ mapView: MLNMapView, withError error: Error) {
            DispatchQueue.main.async { self.onFailure() }
        }
    }
}
