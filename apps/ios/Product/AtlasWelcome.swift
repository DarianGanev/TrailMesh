import SwiftUI
import UIKit

struct AtlasStartup: View {
    let showMapCredit: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var revealed = false

    var body: some View {
        VStack(spacing: 12) {
            TrailMeshLaunchMark(progress: revealed || reduceMotion ? 1 : 0, animated: !reduceMotion)
                .frame(width: 176, height: 114)
                .accessibilityHidden(true)
            Text("Follow the trail")
                .font(.headline)
                .foregroundStyle(.white)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(red: 18 / 255, green: 45 / 255, blue: 38 / 255).ignoresSafeArea())
        .overlay(alignment: .bottom) {
            if showMapCredit {
                Text("Map data © OpenStreetMap contributors")
                    .font(.footnote)
                    .foregroundStyle(.white)
                    .multilineTextAlignment(.center)
                    .padding(24)
            }
        }
        .accessibilityIdentifier("atlas.startup")
        .task {
            if reduceMotion { revealed = true }
            else { withAnimation(.easeInOut(duration: 1.05)) { revealed = true } }
        }
    }
}

/// The two peaks stay fixed while a stroke reveals the original trail cutout.
private struct TrailMeshLaunchMark: View {
    let progress: CGFloat
    let animated: Bool

    var body: some View {
        GeometryReader { geometry in
            let scale = min(geometry.size.width / 218, geometry.size.height / 144)
            ZStack(alignment: .topLeading) {
                path { point, line, curve in
                    point(32, 183); line(103, 60); curve(111, 48, 122, 57)
                    line(144, 76); line(96, 131); line(147, 131); line(99, 193)
                    line(38, 193); curve(26, 193, 32, 183)
                }
                .fill(Color(red: 200 / 255, green: 211 / 255, blue: 203 / 255))
                path { point, line, curve in
                    point(174, 80); line(233, 182); curve(240, 193, 227, 193)
                    line(120, 193); line(179, 114); line(126, 114); line(158, 78)
                    curve(167, 70, 174, 80)
                }
                .fill(Color(red: 103 / 255, green: 137 / 255, blue: 112 / 255))
                path { point, line, _ in
                    point(144, 76); line(96, 131); line(147, 131); line(99, 193)
                    line(120, 193); line(179, 114); line(126, 114); line(158, 78)
                }
                .fill(Color(red: 184 / 255, green: 217 / 255, blue: 140 / 255))
                .mask {
                    if animated {
                        Path { path in
                            path.move(to: CGPoint(x: 110 - 25, y: 194 - 51))
                            path.addLine(to: CGPoint(x: 163 - 25, y: 123 - 51))
                            path.addLine(to: CGPoint(x: 111 - 25, y: 123 - 51))
                            path.addLine(to: CGPoint(x: 154 - 25, y: 74 - 51))
                        }
                        .trim(from: 0, to: progress)
                        .stroke(.white, style: StrokeStyle(lineWidth: 36, lineCap: .round, lineJoin: .round))
                    } else {
                        Color.white
                    }
                }
            }
            .frame(width: 218, height: 144)
            .scaleEffect(scale, anchor: .topLeading)
        }
    }

    private func path(_ draw: ((CGFloat, CGFloat) -> Void, (CGFloat, CGFloat) -> Void,
                               (CGFloat, CGFloat, CGFloat, CGFloat) -> Void) -> Void) -> Path {
        var path = Path()
        draw(
            { x, y in path.move(to: CGPoint(x: x - 25, y: y - 51)) },
            { x, y in path.addLine(to: CGPoint(x: x - 25, y: y - 51)) },
            { cx, cy, x, y in
                path.addQuadCurve(to: CGPoint(x: x - 25, y: y - 51),
                                  control: CGPoint(x: cx - 25, y: cy - 51))
            }
        )
        path.closeSubpath()
        return path
    }
}

struct AtlasWelcome: View {
    private enum Page: Int, CaseIterable {
        case maps, summit, route, reports, nearby

        var title: String {
            switch self {
            case .maps: "Hike beyond coverage"
            case .summit: "Choose a summit"
            case .route: "Hut to summit"
            case .reports: "Loose rocks"
            case .nearby: "Pass the word along"
            }
        }

        var body: String {
            switch self {
            case .maps: "Download a map before you leave. You can plan a hike and exchange trail reports even without cell service."
            case .summit: "Tap Malyovitsa Peak on the map. To find another place, use Search."
            case .route: "Tap the orange marker to see what a hiker spotted on the way up."
            case .reports: "To add your own observation, open Reports, choose Leave a report and mark the spot."
            case .nearby: "Open Nearby, choose a route or area and start sharing. Nearby phones can exchange public reports over Bluetooth."
            }
        }

        var action: String {
            switch self {
            case .maps: "Try a sample hike"
            case .summit: "Choose Malyovitsa Peak"
            case .route: "Read the report"
            case .reports: "See how sharing works"
            case .nearby: "Explore the map"
            }
        }
    }

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var page: Page = .maps
    let finish: (Bool) -> Void

    var body: some View {
        CairnWelcome(
            title: page.title, message: page.body, action: page.action,
            step: page.rawValue, back: page == .maps ? nil : { move(-1) },
            skip: { finish(false) },
            start: {
                if page == .nearby { finish(false) } else { move(1) }
            }
        )
    }

    private func move(_ offset: Int) {
        guard let next = Page(rawValue: page.rawValue + offset) else { return }
        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.2)) {
            page = next
        }
    }
}

struct TourMountain: View {
    let size: CGFloat

    var body: some View {
        Path { path in
            path.addLines([CGPoint(x: 10, y: 3.75), CGPoint(x: 15, y: 13.75),
                           CGPoint(x: 21.25, y: 7.5), CGPoint(x: 27.5, y: 26.25),
                           CGPoint(x: 2.5, y: 26.25)])
            path.closeSubpath()
        }
        .stroke(style: StrokeStyle(lineWidth: 2.375, lineCap: .round, lineJoin: .round))
        .frame(width: 30, height: 30)
        .scaleEffect(size / 30)
        .frame(width: size, height: size)
    }
}

private struct CairnWelcome: View {
    let title: String
    let message: String
    let action: String
    let step: Int
    private var route: Bool { step == 2 || step == 3 }
    private var sharing: Bool { step == 4 }
    private var report: Bool { step == 3 }
    let back: (() -> Void)?
    let skip: () -> Void
    let start: () -> Void

    @Environment(\.colorScheme) private var scheme
    @ScaledMetric(relativeTo: .title) private var titleScale = 1.0
    private let blue = Color(red: 20/255, green: 79/255, blue: 198/255)
    private let skyInk = Color(red: 14/255, green: 36/255, blue: 57/255)
    private var muted: Color {
        scheme == .dark ? Color(red: 189/255, green: 204/255, blue: 218/255)
            : Color(red: 72/255, green: 96/255, blue: 119/255)
    }

    var body: some View {
        GeometryReader { proxy in
            let width = proxy.size.width
            let compact = width <= 355 || proxy.size.height + proxy.safeAreaInsets.top + proxy.safeAreaInsets.bottom <= 720
            ViewThatFits(in: .vertical) {
                VStack(spacing: 0) {
                    hero.frame(minHeight: 160)
                    panel(width: width, compact: compact).fixedSize(horizontal: false, vertical: true)
                }
                ScrollView {
                    VStack(spacing: 0) {
                        hero.frame(height: 200)
                        panel(width: width, compact: compact)
                    }
                }
            }
        }
        .ignoresSafeArea(.container, edges: .bottom)
        .foregroundStyle(scheme == .dark ? .white : Color(red: 12/255, green: 36/255, blue: 59/255))
        .background(scheme == .dark ? Color(red: 16/255, green: 29/255, blue: 42/255) : .white)
    }

    @ViewBuilder private var hero: some View {
        if let back {
            SummitMap(step: step, back: back, skip: skip, choose: start)
        } else {
            valley
        }
    }

    private var valley: some View {
        Color.clear
            .overlay {
                GeometryReader { proxy in
                    Image("MalyovitsaValley")
                        .resizable()
                        .scaledToFill()
                        .frame(width: proxy.size.width, height: proxy.size.height)
                        .clipped()
                        .accessibilityHidden(true)
                }
                .ignoresSafeArea(edges: .top)
            }
            .overlay(alignment: .top) {
                HStack(spacing: 8) {
                    TourMountain(size: 30)
                        .accessibilityHidden(true)
                    Text("TrailMesh").font(.system(size: 24, weight: .heavy)).tracking(-0.7)
                    Spacer(minLength: 0)
                    Button("Skip tour", action: skip)
                        .buttonStyle(.plain)
                        .font(.subheadline.weight(.semibold))
                        .frame(minHeight: 44)
                }
                .foregroundStyle(skyInk)
                .padding(.leading, 26)
                .padding(.trailing, 28)
                .padding(.bottom, 36)
                .background(LinearGradient(colors: [.white.opacity(0.6), .clear], startPoint: .top, endPoint: .bottom))
            }
    }

    private func metric(_ value: String, _ label: String, _ width: CGFloat) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(value)
                .font(.system(size: min(24, max(19, width * 0.057)), weight: .bold))
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.75)
            Text(label).font(.footnote.weight(.medium)).foregroundStyle(muted)
        }
    }

    private func panel(width: CGFloat, compact: Bool) -> some View {
        let size = (back == nil ? min(34, max(25, width * 0.076)) : min(32, max(26, width * 0.074))) * titleScale
        return VStack(alignment: .leading, spacing: 0) {
            Text(title)
                .font(.system(size: size, weight: .bold))
                .tracking(-0.035 * size)
                .accessibilityAddTraits(.isHeader)
            if report {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Sample report · 38 min ago")
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(muted)
                    Text("Loose stones on the turn above the lake. The path is still visible.")
                        .font(compact ? .subheadline : .body)
                        .lineSpacing(4)
                }
                .padding(.leading, 17)
                .overlay(alignment: .leading) {
                    Rectangle().fill(Color(red: 191/255, green: 99/255, blue: 38/255)).frame(width: 3)
                }
                .padding(.top, 12)
            } else if route {
                HStack(spacing: 0) {
                    metric("4.1 km", "Distance", width)
                    Spacer(minLength: 4)
                    Divider()
                    metric("2 h 08 m", "Est. time", width).padding(.leading, width * 0.05)
                    Spacer(minLength: 4)
                    Divider()
                    metric("740 m", "Ascent", width).padding(.leading, width * 0.05)
                }
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, compact ? 12 : 20)
                .padding(.bottom, compact ? 8 : 16)
                Divider()
            }
            Text(message)
                .font(compact ? .subheadline : .body)
                .lineSpacing(4)
                .foregroundStyle(muted)
                .padding(.top, compact ? 8 : (route ? 16 : 12))
            if sharing {
                HStack(spacing: 8) {
                    Image(systemName: "lock")
                        .frame(width: 21, height: 21)
                        .foregroundStyle(scheme == .dark ? muted : blue)
                        .accessibilityHidden(true)
                    Text("Reports include the spot, time and note. Your route and live location stay private.")
                        .font(.subheadline.weight(.medium))
                        .lineSpacing(3)
                }
                .padding(.top, compact ? 12 : 20)
            } else if !route {
                HStack(spacing: 8) {
                    Image(systemName: back == nil ? "arrow.down.to.line" : "house")
                        .frame(width: 21, height: 21)
                        .foregroundStyle(scheme == .dark ? muted : blue)
                        .accessibilityHidden(true)
                    Text(back == nil ? "Settings → Offline maps" : "From Malyovitsa Hut")
                        .font((compact ? Font.footnote : .subheadline).weight(.medium))
                }
                .padding(.top, compact ? 12 : 20)
            }
            Button(action: start) {
                Text(action)
                    .font(.body.weight(.semibold))
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity, minHeight: compact ? 48 : 52)
                    .background(blue, in: Capsule())
            }
            .buttonStyle(.plain)
            .padding(.top, compact ? 16 : 24)
            if sharing {
                Text("Sharing stays off in this demo.")
                    .font(.footnote)
                    .foregroundStyle(muted)
                    .frame(maxWidth: .infinity, minHeight: 44)
            } else if back == nil {
                Link(destination: URL(string: "https://www.openstreetmap.org/copyright")!) {
                    Text("Map data © \(Text("OpenStreetMap contributors").underline())")
                        .font(.footnote)
                        .foregroundStyle(muted)
                        .frame(maxWidth: .infinity, minHeight: 44)
                }
            }
        }
        .padding(.horizontal, compact ? 18 : 24)
        .padding(.top, compact ? 16 : 24)
        .padding(.bottom, back == nil || sharing ? 18 : 22)
        .background(scheme == .dark ? Color(red: 16/255, green: 29/255, blue: 42/255) : .white,
                    in: RoundedRectangle(cornerRadius: back == nil ? 0 : 28))
        .padding(.top, back == nil ? 0 : -26)
    }
}
