import CoreBluetooth
import Observation
import SwiftUI
import TrailMeshMaps
import TrailMeshReports
import UIKit

@MainActor
@Observable
final class FieldNearbySession: NSObject, @preconcurrency CBCentralManagerDelegate {
    enum Scope: Equatable { case route, area }

    private static let intentKey = "fieldReportSessionIntended"
    private(set) var scope: Scope = .route
    private(set) var area: MapPoint?
    private(set) var intended = false
    private(set) var didStop = false
    private(set) var wasInterrupted = UserDefaults.standard.bool(forKey: FieldNearbySession.intentKey)
    private(set) var state: ReportSessionState = .stopped
    private(set) var bluetooth: CBManagerState = .unknown
    private(set) var received = 0
    private(set) var receiptRevision: UInt64 = 0
    private(set) var opening = false

    @ObservationIgnored private var foreground = false
    @ObservationIgnored private var context: RelevanceContext?
    @ObservationIgnored private var session: ReportSessionCoordinator?
    @ObservationIgnored private var bluetoothManager: CBCentralManager?
    @ObservationIgnored private var startTask: Task<Void, Never>?

    func selectRoute() {
        guard !intended else { return }
        scope = .route
    }

    func chooseArea(_ point: MapPoint) {
        guard !intended else { return }
        area = point
        scope = .area
    }

    func canStart(route: HikingRoute?) -> Bool {
        configuration(for: route) != nil
    }

    func start(route: HikingRoute?, consent: Bool) {
        guard consent, !intended, foreground, let configuration = configuration(for: route) else { return }
        // Capture the route or area only at the user’s explicit start.
        context = configuration
        intended = true
        didStop = false
        wasInterrupted = false
        received = 0
        UserDefaults.standard.set(true, forKey: Self.intentKey)
        bluetoothManager = CBCentralManager(delegate: self, queue: .main,
                                             options: [CBCentralManagerOptionShowPowerAlertKey: false])
        openStorage()
    }

    func stop() {
        didStop = intended
        intended = false
        startTask?.cancel()
        startTask = nil
        opening = false
        session?.stop()
        session = nil
        bluetoothManager?.delegate = nil
        bluetoothManager = nil
        bluetooth = .unknown
        context = nil
        state = .stopped
        area = nil
        wasInterrupted = false
        UserDefaults.standard.removeObject(forKey: Self.intentKey)
    }

    func setForeground(_ active: Bool) {
        guard foreground != active else { return }
        foreground = active
        synchronizeRadio()
    }

    func retry() {
        guard intended, foreground else { return }
        if let session {
            if bluetooth == .poweredOn, session.state != .running { session.resume() }
        } else {
            openStorage()
        }
    }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        guard central === bluetoothManager, intended else { return }
        bluetooth = central.state
        synchronizeRadio()
    }

    private func configuration(for route: HikingRoute?) -> RelevanceContext? {
        switch scope {
        case .route:
            guard let route, let corridor = try? route.reportRelevance() else { return nil }
            return RelevanceContext(route: corridor)
        case .area:
            guard let area else { return nil }
            let center = RelevancePoint(latitude: area.latE7, longitude: area.lonE7)
            return RelevanceContext(manualArea: RelevanceArea(center: center, radius: 5_000))
        }
    }

    private func openStorage() {
        guard startTask == nil else { return }
        opening = true
        startTask = Task { [weak self] in
            do {
                let repository = try await ProductReportStorage.shared.repository(.field)
                guard !Task.isCancelled, let self, self.intended else { return }
                defer { self.opening = false; self.startTask = nil }
                let radio = ProductNearbyRadio(serviceID: ReportAdvertisement.fieldServiceID)
                let session = ReportSessionCoordinator(repository: repository, radio: radio)
                self.session = session
                session.onChange = { [weak self, weak session] in
                    guard let self, let session, session === self.session else { return }
                    self.state = session.state
                }
                session.onReportStored = { [weak self, weak session] in
                    guard let self else { return }
                    self.receiptRevision &+= 1
                    if let session, session === self.session, self.intended { self.received += 1 }
                }
                session.setForeground(self.foreground && self.bluetooth == .poweredOn)
                session.start(context: self.context ?? RelevanceContext(), publicSharingConsent: true)
            } catch {
                guard !Task.isCancelled, let self, self.intended else { return }
                self.opening = false
                self.startTask = nil
                self.state = .paused(.storageFailure)
            }
        }
    }

    private func synchronizeRadio() {
        guard let session else { return }
        let canRun = foreground && bluetooth == .poweredOn
        if !canRun, session.state != .paused(.foregroundRequired) {
            session.setForeground(false)
        } else if canRun, session.state == .paused(.foregroundRequired) {
            session.setForeground(true)
        }
    }
}

struct FieldNearbyView: View {
    let nearby: FieldNearbySession
    let route: HikingRoute?
    let pickArea: () -> Void
    @State private var consent = false
    @Environment(\.openURL) private var openURL

    var body: some View {
        AtlasSheet(title: "Nearby") {
            if nearby.intended {
                AtlasRow(title: status,
                         subtitle: nearby.scope == .route ? "Along your planned route" : "Within 5 km of your selected point",
                         icon: nearby.state == .running ? "antenna.radiowaves.left.and.right" : "pause.circle")
                if nearby.received > 0 { Text("Reports saved on this phone: \(nearby.received)") }
                Text("Keep TrailMesh open while you share.").foregroundStyle(AtlasStyle.muted)
                if nearby.state == .paused(.storageFailure) || (nearby.state == .paused(.radioUnavailable) && nearby.bluetooth == .poweredOn) {
                    Button("Try again") { nearby.retry() }.frame(minHeight: 44)
                }
                if nearby.bluetooth == .unauthorized || nearby.state == .paused(.radioUnavailable) {
                    Button("Open Settings") {
                        if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                    }
                    .frame(minHeight: 44)
                }
            } else {
                if nearby.wasInterrupted {
                    Text("Your previous session ended when TrailMesh closed.")
                        .font(.subheadline).foregroundStyle(AtlasStyle.muted)
                    Button("Dismiss previous session") { nearby.stop() }.frame(minHeight: 44)
                } else if nearby.didStop {
                    Label("Sharing stopped", systemImage: "stop.circle")
                }
                Text("Exchange public reports with hikers nearby. Your route and live location stay private.").font(.subheadline).foregroundStyle(AtlasStyle.muted)
                VStack(spacing: 0) {
                    Button { nearby.selectRoute() } label: {
                        AtlasRow(title: "Your planned route", subtitle: route == nil ? "Plan a route first" : nil,
                                 icon: nearby.scope == .route && route != nil ? "checkmark.circle.fill" : "circle")
                    }
                    .buttonStyle(.plain)
                    .disabled(route == nil)
                    .accessibilityAddTraits(nearby.scope == .route && route != nil ? .isSelected : [])
                    AtlasDivider()
                    Button(action: pickArea) {
                        AtlasRow(title: "An area on the map", subtitle: nearby.area == nil ? "5 km radius" : "Area selected",
                                 icon: nearby.scope == .area ? "checkmark.circle.fill" : "circle")
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(nearby.scope == .area ? .isSelected : [])
                    AtlasDivider()
                }
                Toggle("Share public reports this session", isOn: $consent).tint(AtlasStyle.accent)
                Text("Other hikers can receive the report’s location, time and note. Your route and live location stay on this phone. Sharing pauses when TrailMesh leaves the foreground.")
                    .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            }
        } footer: {
            AtlasFooter {
                if nearby.intended {
                    Button("Stop sharing", role: .destructive) { nearby.stop(); consent = false }
                        .buttonStyle(AtlasActionStyle(destructive: true))
                } else {
                    Button("Start sharing") { nearby.start(route: route, consent: consent) }
                        .buttonStyle(AtlasActionStyle())
                        .disabled(!consent || !nearby.canStart(route: route))
                }
            }
        }
    }

    private var status: String {
        if nearby.opening { return "Opening report storage…" }
        if nearby.state == .paused(.storageFailure) { return "Report storage is unavailable. Check the device clock and try again." }
        if nearby.state == .paused(.configurationRequired) { return "The selected route is unavailable. Stop sharing to choose an area." }
        switch nearby.bluetooth {
        case .poweredOff: return "Bluetooth is off. Turn it on to share."
        case .unauthorized: return "Allow Bluetooth in Settings to share."
        case .unsupported: return "Bluetooth sharing is unavailable on this device."
        case .poweredOn:
            switch nearby.state {
            case .running: return "Sharing while TrailMesh is open"
            case .paused(.radioUnavailable): return "Nearby stopped. Check Bluetooth and Local Network access, then try again."
            default: return "Sharing paused"
            }
        default: return "Waiting for Bluetooth…"
        }
    }
}
