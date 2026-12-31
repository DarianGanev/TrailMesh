import CoreLocation
import Observation
import SwiftUI
import TrailMeshMaps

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
