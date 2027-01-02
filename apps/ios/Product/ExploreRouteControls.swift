import CoreLocation
import MapLibre
import UIKit
import SwiftUI
import TrailMeshMaps
import TrailMeshReports

extension ExploreView {
    func gapPanel(_ points: [MapPoint]) -> some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack {
                Text("Beyond the trail").font(.title2.bold())
                Spacer()
                mapTool("Clear route", icon: "xmark") { clearRoute() }
                    .background(AtlasStyle.subtle, in: Circle())
            }
            Text("The mapped route ends \(gapDistance(points[0], points[1])) m from your pin. The dashed line shows the gap, not a walkable path.")
                .foregroundStyle(AtlasStyle.muted)
            HStack {
                Button("Draw path") {
                    clearRoute()
                    sketch = [points[0]]
                }.buttonStyle(CairnSecondaryAction())
                Button("Route to trail") { acceptedGap = route.geometryID }.buttonStyle(AtlasActionStyle())
            }
        }
        .padding(18)
        .background(AtlasStyle.surface, in: RoundedRectangle(cornerRadius: 28))
    }

    func routeControls(_ result: HikingRoute) -> some View {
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
                if routeGap.count == 2 {
                    let points = routeGap
                    Text("Mapped section · stops \(gapDistance(points[0], points[1])) m before the pin")
                        .font(.subheadline.bold())
                }
                Text(routeOriginSummary).font(.subheadline).foregroundStyle(AtlasStyle.muted).padding(.top, 8)
            }
            routeMetrics(result).padding(.vertical, route.navigating ? 13 : 16)
            if !route.navigating {
                let names = ["Ungraded", "Easy paths", "Mountain paths", "Demanding mountain paths",
                             "Alpine trails", "Demanding alpine trails", "Difficult alpine trails"]
                HStack {
                    Text("Grade \(route.maximumTrailGrade) · \(names[route.maximumTrailGrade])")
                        .font(.subheadline.bold())
                    Spacer()
                    Button {
                        fullscreenRoute = true
                        cameraRequest = ExploreCameraRequest(command: .fullscreen(result.points))
                    } label: {
                        Label("Fullscreen", systemImage: "viewfinder").font(.subheadline.weight(.medium))
                            .frame(minHeight: 44)
                    }.foregroundStyle(AtlasStyle.accent)
                }
                if let high = result.elevationMeters.max(), result.elevationMeters.count > 1 {
                    CairnProfile(route: result, hiking: false, remaining: nil).id(route.geometryID)
                    let listed = routeEnd.flatMap { ExplorePlaceDetails.elevations[$0.id] }
                    let terrain = "Terrain high \(Int(high.rounded()).formatted()) m"
                    Button { showingElevation = true } label: {
                        HStack {
                            AtlasRow(title: "Elevation details",
                                     subtitle: listed.map { "Listed \($0.formatted()) m · " + terrain } ?? terrain,
                                     icon: "chart.xyaxis.line")
                            Image(systemName: "chevron.right").font(.caption).foregroundStyle(AtlasStyle.muted)
                        }.frame(minHeight: 58)
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("route.elevation.details")
                    .sheet(isPresented: $showingElevation) {
                        elevationSheet(result, listed: listed, terrain: terrain)
                            .atlasPresentation(0.52)
                    }
                } else {
                    Text("Elevation profile unavailable").font(.subheadline).foregroundStyle(AtlasStyle.muted)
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

    private func elevationSheet(_ result: HikingRoute, listed: Int?, terrain: String) -> some View {
        AtlasSheet("Elevation") {
            if let end = routeEnd { Text(end.displayName).foregroundStyle(AtlasStyle.muted) }
            if let listed {
                AtlasRow(title: "Listed elevation", icon: "mountain.2", detail: "\(listed.formatted()) m")
            }
            Text("\(terrain). The profile samples the route and may miss the exact summit.")
                .font(.subheadline)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(12)
                .background(AtlasStyle.subtle, in: RoundedRectangle(cornerRadius: 14))
            if let start = result.elevationMeters.first, let finish = result.elevationMeters.last {
                let net = Int((finish - start).rounded())
                HStack(spacing: 12) {
                    metric("Total descent", "\((result.elevationLossMeters ?? 0).formatted()) m")
                    metricRule
                    metric(net <= 0 ? "Net drop" : "Net rise", "\(abs(net).formatted()) m")
                }
                Text("Every downhill section counts toward descent. Net change compares the start and finish.")
                    .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            }
        }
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
                metric("Est. time", route.remainingSeconds.map { durationText($0) } ?? "—")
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
                metric(down ? "Total descent" : "Total ascent", change.map { "\($0.formatted()) m" } ?? "—")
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

    func mapControlPanel(@ViewBuilder content: () -> some View) -> some View {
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
}
