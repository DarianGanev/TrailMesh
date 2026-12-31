import CoreLocation
import MapLibre
import UIKit
import SwiftUI
import TrailMeshMaps
import TrailMeshReports

struct ExploreView: View {
    enum ReportDestination: Identifiable {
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
    @State var route = ExploreRoute()
    @State var location = ExploreLocation()
    @State var showingRoutes = false
    @State var plannerDestination: Place?
    @State var plannerStart: Place?
    @State var plannerStops: [Place] = []
    @State private var draftMarkers: [Place] = []
    @State var namingPlan: SavedPlan?
    @State var showLibraryAfterNaming = false
    @State var routeName = ""
    @AppStorage("savedRouteTitles") var routeTitles = Data()
    @State var routeStops: [Place] = []
    @State var routeStart: Place?
    @State var routeEnd: Place?
    @State var editingRoute = false
    @State var showingHikePanel = true
    @State var confirmingEndHike = false
    @State var showingPlaceDetails = false
    @State private var planAfterPlaceDetails = false
    @State var followsHikePosition = true
    @State var locating = false
    @State var locationNotice: String?
    @State var reports = ExploreReports()
    @State private var reportDraft = ExploreReportDraft()
    @State var reportDestination: ReportDestination?
    @State var pickingReportLocation = false
    @State var pickingNearbyArea = false
    @State var showingNearby = false
    @State var nearby = FieldNearbySession()
    @State var pickerNotice: String?
    @State var pickCenterRequest: UUID?
    @State private var reportNotice: String?
    private struct MarkerRefresh: Equatable {
        let styleURL: URL
        let revision: UUID
        let foreground: Bool
    }

    @State private var markerRevision = UUID()
    @State var reportClock = Date.now
    @State private var showingOfflineMaps = false
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.dynamicTypeSize) private var typeSize
    @AppStorage(AtlasAppearance.preferenceKey) private var appearance = AtlasAppearance.system
    @AppStorage("trailmesh.completedWelcome") private var completedWelcome = false
    @State private var showingWelcome = false
    @State private var initialMapCheckComplete = false
    @State var showingSettings = false
    @State private var showCatalogAfterWelcome = false
    @State private var replayAfterSettings = false
    @State private var openReportsAfterSettings = false
    @State private var needsMapForNearby = false
    @AppStorage("trailmesh.launchMapCreditSeen") private var launchMapCreditSeen = false
    @State var showingSearch = false
    @State private var searchSelection: Place?
    @AppStorage("savedPlaces") var savedPlaces = ""
    @AppStorage("savedRoute") var savedRoute = ""
    @State var savedGrade: Int?
    @State var savedSelection: Place?
    @State var showingLayers = false
    @State var showingSaved = false
    @State var searchAfterSaved = false
    @State var selectedPlace: Place?
    @State var visiblePlaceID: String?
    @State var mapViewport = ExploreMapViewport()
    @State var cameraRequest: ExploreCameraRequest?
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
                if phase == .background { route.resetProgress() }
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

    func covered(_ point: MapPoint) -> Bool {
        guard case .ready(let resources) = model.state else { return false }
        return resources.contains(point)
    }

    var reportCoverage: DownloadedCoverage? {
        if case .ready(let resources) = model.state { return resources.coverage }
        return nil
    }

    func openReports() {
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

    func editRoute() {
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

    private func openPlannerAfterPlaceDetails() {
        guard planAfterPlaceDetails else { return }
        planAfterPlaceDetails = false
        showingRoutes = true
    }

    private func stopHike() {
        route.stop()
        location.follow(false)
        if let result = route.result {
            cameraRequest = ExploreCameraRequest(command: .route(result.points))
        }
    }

    func startHike() {
        route.start(using: location.recentFix)
        showingHikePanel = true
        followsHikePosition = true
        location.follow(true)
        centerOnHikePosition()
    }

    func centerMap(on point: MapPoint) {
        let panelVisible = route.result != nil && (!route.navigating || showingHikePanel)
        cameraRequest = ExploreCameraRequest(command: .location(point, abovePanel: panelVisible))
    }

    func centerOnHikePosition() {
        guard followsHikePosition, let fix = location.recentFix,
              let point = MapPoint(coordinate: fix.coordinate),
              covered(point) else { return }
        centerMap(on: point)
    }

    func clearRoute() {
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
