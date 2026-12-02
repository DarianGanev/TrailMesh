import SwiftUI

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
        case maps, reports, nearby

        var title: String {
            switch self {
            case .maps: "Find your way offline"
            case .reports: "See what’s changed on the trail"
            case .nearby: "Share with hikers nearby"
            }
        }

        var body: String {
            switch self {
            case .maps: "Download a region before you leave. Search for huts and summits and plan a hike without a connection."
            case .reports: "See reports from other hikers on the map. If you spot a problem, leave a report where it happened."
            case .nearby: "Start Nearby to exchange public reports with hikers around you while TrailMesh is open, even without internet."
            }
        }

        var action: String {
            switch self {
            case .maps: "See how reports work"
            case .reports: "See how Nearby works"
            case .nearby: "Choose a map"
            }
        }
    }

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var page: Page = .maps
    @AccessibilityFocusState private var headingFocused: Bool
    let finish: (Bool) -> Void

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                if page != .maps {
                    Button { move(-1) } label: {
                        Label("Back", systemImage: "chevron.left")
                            .frame(minHeight: 44)
                    }
                }
                Spacer()
                Button("Explore first") { finish(false) }
                    .frame(minHeight: 44)
            }
            .padding(.horizontal, 24)

            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    WelcomeMapScene(step: page.rawValue, reduceMotion: reduceMotion)
                        .frame(maxWidth: 300)
                        .frame(maxWidth: .infinity)
                    Text(page.title)
                        .font(.largeTitle.bold())
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityFocused($headingFocused)
                    Text(page.body)
                        .font(.title3)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                    ProgressView(value: Double(page.rawValue + 1), total: Double(Page.allCases.count))
                        .tint(AtlasStyle.accent)
                        .accessibilityLabel("Welcome")
                        .accessibilityValue("Step \(page.rawValue + 1) of \(Page.allCases.count)")
                }
                .frame(maxWidth: 460, alignment: .leading)
                .padding(24)
                .frame(maxWidth: .infinity)
            }
            Button {
                if page == .nearby { finish(true) } else { move(1) }
            } label: {
                Text(page.action)
                    .frame(maxWidth: 460, minHeight: 44)
            }
            .buttonStyle(.borderedProminent)
            .padding(.horizontal, 24)
            .padding(.vertical, 12)
        }
        .tint(AtlasStyle.accent)
        .background(AtlasStyle.surface.ignoresSafeArea())
    }

    private func move(_ offset: Int) {
        guard let next = Page(rawValue: page.rawValue + offset) else { return }
        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.2)) {
            page = next
        }
        headingFocused = true
    }
}

private struct WelcomeMapScene: View {
    let step: Int
    let reduceMotion: Bool
    @State private var routeRevealed = false

    // A single mapped OSM path from the demo crop, with no summit itinerary.
    private static let trail: [(CGFloat, CGFloat)] = [
        (209.9, 140.6), (204.4, 135.9), (204.1, 128.9), (194.0, 132.5),
        (168.2, 158.1), (161.4, 160.6), (162.8, 176.0), (143.5, 228.4)
    ]

    var body: some View {
        GeometryReader { geometry in
            let size = geometry.size
            ZStack(alignment: .bottomLeading) {
                Image("WelcomeTerrain")
                    .resizable()
                    .frame(width: size.width, height: size.height)
                route(in: size)
                    .trim(from: 0, to: routeRevealed || reduceMotion ? 1 : 0)
                    .stroke(.white, style: StrokeStyle(lineWidth: 7, lineCap: .round, lineJoin: .round))
                route(in: size)
                    .trim(from: 0, to: routeRevealed || reduceMotion ? 1 : 0)
                    .stroke(Color(red: 0, green: 107 / 255, blue: 133 / 255),
                            style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))
                if step >= 1 {
                    marker("text.bubble.fill", color: Color(red: 0.46, green: 0.24, blue: 0.13))
                        .position(point(143.5, 228.4, in: size))
                        .transition(.opacity)
                }
                if step >= 2 {
                    Path { path in
                        path.move(to: point(143.5, 228.4, in: size))
                        path.addQuadCurve(to: point(232, 257, in: size), control: point(204, 175, in: size))
                    }
                    .stroke(AtlasStyle.accent, style: StrokeStyle(lineWidth: 2, lineCap: .round, dash: [3, 6]))
                    marker("iphone", color: AtlasStyle.accent)
                        .position(point(232, 257, in: size))
                        .transition(.opacity)
                }
            }
            .accessibilityHidden(true)
            .clipShape(RoundedRectangle(cornerRadius: 22))
        }
        .aspectRatio(393.0 / 500.0, contentMode: .fit)
        .overlay(alignment: .bottomLeading) {
            VStack(alignment: .leading, spacing: 2) {
                Link("© OpenStreetMap", destination: URL(string: "https://www.openstreetmap.org/copyright")!)
                Link("Terrain credits", destination: URL(string: "https://github.com/tilezen/joerd/blob/master/docs/attribution.md")!)
            }
            .font(.caption2)
            .foregroundStyle(.primary)
            .padding(.horizontal, 8)
            .frame(minHeight: 44)
            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12))
            .padding(6)
        }
        .task {
            withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.85)) { routeRevealed = true }
        }
    }

    private func route(in size: CGSize) -> Path {
        Path { path in
            path.addLines(Self.trail.map { x, y in point(x, y, in: size) })
        }
    }

    private func point(_ x: CGFloat, _ y: CGFloat, in size: CGSize) -> CGPoint {
        CGPoint(x: x * size.width / 393, y: y * size.height / 500)
    }

    private func marker(_ symbol: String, color: Color) -> some View {
        Image(systemName: symbol)
            .font(.system(size: 11, weight: .semibold))
            .foregroundStyle(.white)
            .frame(width: 23, height: 23)
            .background(color, in: Circle())
            .overlay { Circle().strokeBorder(.white, lineWidth: 1.5) }
    }
}
