import CoreLocation
import MapLibre
import UIKit
import SwiftUI
import TrailMeshMaps
import TrailMeshReports

extension ExploreView {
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
