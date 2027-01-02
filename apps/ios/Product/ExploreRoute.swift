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
            let limits = grade == -1 ? Array(1...6) : [grade]
            var chosen: (HikingRoute, Int)?
            for limit in limits {
                try Task.checkCancellation()
                guard requestID == id else { return false }
                do {
                    var legs: [HikingRoute] = []
                    for (start, end) in zip(points, points.dropFirst()) {
                        guard start != end else { throw MapFailure.noRoute }
                        let leg = try await connectedRoute(resources, from: start, to: end, grade: limit, request: id)
                        legs.append(leg)
                    }
                    if let joined = HikingRoute.joined(legs) {
                        chosen = (joined, limit)
                        break
                    }
                } catch MapFailure.noRoute where grade == -1 { continue }
            }
            guard let (route, resolvedGrade) = chosen else { throw MapFailure.noRoute }
            try Task.checkCancellation()
            guard requestID == id else { return false }
            resetProgress()
            result = route
            geometryID = id
            self.destination = destination
            maximumTrailGrade = resolvedGrade
            return true
        } catch {
            guard requestID == id, !Task.isCancelled else { return false }
            switch error {
            case MapFailure.outsideCoverage: self.error = "These points need connected downloaded trails. Online map coverage alone cannot provide a hiking route."
            case MapFailure.noRoute: self.error = grade == -1 ? "No mapped route connects these places." : "No route at grade \(grade). Check the endpoints and trail grade."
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
