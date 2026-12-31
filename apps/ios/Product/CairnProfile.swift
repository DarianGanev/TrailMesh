import SwiftUI
import TrailMeshMaps
import TrailMeshReports
import UIKit

struct CairnProfile: View {
    let route: HikingRoute
    let hiking: Bool
    let remaining: Double?
    @State private var selection: Double?

    private var progress: Double? {
        guard hiking, let remaining, route.distanceKm > 0 else { return nil }
        return max(0, min(1, 1 - remaining / route.distanceKm))
    }

    private func metres(_ height: Double) -> String {
        "\(Int(height.rounded()).formatted()) m"
    }

    private var readout: String {
        let samples = route.elevationMeters
        guard let selection, samples.count > 1 else { return "Slide along the trail" }
        let index = Int((selection * Double(samples.count - 1)).rounded())
        return (route.distanceKm * selection).formatted(.number.precision(.fractionLength(1))) + " km · " + metres(samples[index])
    }

    var body: some View {
        let values = route.elevationMeters
        if values.count > 1, let low = values.min(), let high = values.max() {
            if hiking {
                graph(values, low: low, high: high)
                    .frame(height: 37)
                    .accessibilityHidden(true)
            } else {
                profile(values, low: low, high: high)
            }
        } else if !hiking {
            Text("Elevation profile unavailable for this map.").font(.subheadline).foregroundStyle(AtlasStyle.muted)
        }
    }

    private func profile(_ values: [Double], low: Double, high: Double) -> some View {
        VStack(spacing: 8) {
            HStack {
                Text("Elevation").font(.subheadline.weight(.semibold))
                Spacer()
                Text(readout).font(.footnote).foregroundStyle(AtlasStyle.muted)
            }
            HStack(alignment: .top, spacing: 8) {
                VStack(spacing: 4) {
                    interactiveGraph(values, low: low, high: high)
                    distanceLabels
                }
                VStack(alignment: .leading) {
                    Text(metres(high))
                    Spacer()
                    Text(metres(low))
                }.frame(height: 74)
            }
            .font(.caption2)
            .foregroundStyle(AtlasStyle.muted)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Elevation profile")
        .accessibilityValue(readout + ", " + metres(low) + " to " + metres(high))
        .accessibilityIdentifier("atlas.route.profile")
        .accessibilityAdjustableAction { direction in
            let step: Double = direction == .increment ? 0.05 : -0.05
            let next = (selection ?? 0) + step
            selection = max(0, min(1, next))
        }
    }

    private func interactiveGraph(_ values: [Double], low: Double, high: Double) -> some View {
        GeometryReader { proxy in
            let width = max(proxy.size.width, 1)
            graph(values, low: low, high: high)
                .contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance: 0).onChanged { event in
                    let fraction = Double(event.location.x / width)
                    selection = min(1, max(0, fraction))
                })
        }
        .frame(height: 74)
    }

    private var distanceLabels: some View {
        HStack(spacing: 0) {
            ForEach(0..<4) { tick in
                let distance = route.distanceKm * Double(tick) / 4.0
                Text(distance.formatted(.number.precision(.fractionLength(0...1))))
                Spacer(minLength: 0)
            }
            Text(route.distanceKm.formatted(.number.precision(.fractionLength(1))) + " km")
        }
    }

    private func graph(_ values: [Double], low: Double, high: Double) -> some View {
        Canvas { ctx, size in
            let span = max(high - low, 1)
            let points = values.enumerated().map { index, value in
                CGPoint(x: size.width * CGFloat(index) / CGFloat(values.count - 1),
                        y: 3 + (size.height - (hiking ? 12 : 8)) * CGFloat((high - value) / span))
            }
            if !hiking {
                for fraction: CGFloat in [0.05, 0.5, 0.95] {
                    var rule = Path()
                    rule.move(to: CGPoint(x: 0, y: size.height * fraction))
                    rule.addLine(to: CGPoint(x: size.width, y: size.height * fraction))
                    ctx.stroke(rule, with: .color(AtlasStyle.rule), style: StrokeStyle(lineWidth: 1, dash: [3, 3]))
                }
            }
            var line = Path()
            line.addLines(points)
            var fill = line
            let baselineY = hiking ? size.height - 9 : size.height
            fill.addLine(to: CGPoint(x: size.width, y: baselineY))
            fill.addLine(to: CGPoint(x: 0, y: baselineY))
            fill.closeSubpath()
            let gradient = Gradient(colors: [AtlasStyle.accent.opacity(0.32), AtlasStyle.accent.opacity(0.05)])
            ctx.fill(fill, with: .linearGradient(gradient, startPoint: .zero, endPoint: CGPoint(x: 0, y: baselineY)))
            ctx.stroke(line, with: .color(AtlasStyle.accent), lineWidth: 1.8)
            if let fraction = hiking ? progress : selection {
                let p = points[Int((fraction * Double(points.count - 1)).rounded())]
                let x = hiking ? 8 + CGFloat(fraction) * max(0, size.width - 16) : p.x
                let y = hiking ? baselineY : p.y
                if hiking {
                    var baseline = Path()
                    baseline.move(to: CGPoint(x: 0, y: y))
                    baseline.addLine(to: CGPoint(x: size.width, y: y))
                    ctx.stroke(baseline, with: .color(AtlasStyle.muted.opacity(0.25)), lineWidth: 4)
                }
                var track = Path()
                track.move(to: CGPoint(x: hiking ? 0 : x, y: hiking ? y : 0))
                track.addLine(to: CGPoint(x: x, y: hiking ? y : size.height))
                ctx.stroke(track, with: .color(AtlasStyle.accent), lineWidth: hiking ? 4 : 1)
                let dot = Path(ellipseIn: CGRect(x: x - 7, y: y - 7, width: 14, height: 14))
                ctx.fill(dot, with: .color(AtlasStyle.accent))
                ctx.stroke(dot, with: .color(.white), lineWidth: 3)
            }
        }
    }
}
