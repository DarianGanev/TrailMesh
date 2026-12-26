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
                    Path { path in
                        path.addLines([CGPoint(x: 10, y: 3.75), CGPoint(x: 15, y: 13.75),
                                       CGPoint(x: 21.25, y: 7.5), CGPoint(x: 27.5, y: 26.25),
                                       CGPoint(x: 2.5, y: 26.25)])
                        path.closeSubpath()
                    }
                    .stroke(style: StrokeStyle(lineWidth: 2.375, lineCap: .round, lineJoin: .round))
                    .frame(width: 30, height: 30)
                    .accessibilityHidden(true)
                    Text("Cairn").font(.system(size: 24, weight: .heavy)).tracking(-0.7)
                    Spacer(minLength: 0)
                    Button("Skip tour", action: skip)
                        .buttonStyle(.plain)
                        .font(.subheadline.weight(.semibold))
                        .frame(minHeight: 44)
                }
                .foregroundStyle(skyInk)
                .padding(.leading, 26)
                .padding(.trailing, 28)
                .padding(.top, 8)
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
        .padding(.bottom, back == nil || sharing ? (compact ? 4 : 8) : (compact ? 16 : 20))
        .background(scheme == .dark ? Color(red: 16/255, green: 29/255, blue: 42/255) : .white,
                    in: RoundedRectangle(cornerRadius: back == nil ? 0 : 28))
        .padding(.top, back == nil ? 0 : -26)
    }
}

private struct SampleTrail: View {
    let points: [CGPoint]
    let x: CGFloat
    let y: CGFloat
    let zoom: CGFloat
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var revealed = false

    var body: some View {
        let path = Path { line in
            line.addLines(points.map { CGPoint(x: x + $0.x * zoom, y: y + $0.y * zoom) })
        }
        let trail = path.trim(from: 0, to: revealed || reduceMotion ? 1 : 0)
        ZStack {
            trail.stroke(.white, style: StrokeStyle(lineWidth: 9, lineCap: .round, lineJoin: .round))
            trail.stroke(Color(red: 21/255, green: 91/255, blue: 216/255),
                         style: StrokeStyle(lineWidth: 5, lineCap: .round, lineJoin: .round))
        }
        .allowsHitTesting(false)
        .onAppear {
            withAnimation(reduceMotion ? nil : .easeOut(duration: 0.9)) { revealed = true }
        }
    }
}

private struct SummitMap: View {
    let step: Int
    private var route: Bool { step == 2 || step == 3 }
    private var sharing: Bool { step == 4 }
    private var report: Bool { step == 3 }
    let back: () -> Void
    let skip: () -> Void
    let choose: () -> Void

    private let blue = Color(red: 21/255, green: 79/255, blue: 202/255)
    private static let points: [CGPoint] = {
        guard let data = NSDataAsset(name: "CairnRoute")?.data else { return [] }
        return (try? JSONDecoder().decode([CGPoint].self, from: data)) ?? []
    }()
    private static let terrain = NSDataAsset(name: "CairnTerrain").flatMap { UIImage(data: $0.data) }

    var body: some View {
        Color.clear
            .overlay {
                GeometryReader { proxy in
                    let w = proxy.size.width
                    let h = proxy.size.height
                    let top = min(114, h * 0.34)
                    let bottom = h - 64
                    let target = route && Self.points.indices.contains(284) ? Self.points[284] : CGPoint(x: 1609, y: 2025)
                    let zoom = report ? 0.78 : min((bottom - top) / 714, (w - 128) / 355, 0.72)
                    let z = max(w / 3200, h / 3200, zoom)
                    let x = w / 2 - (report ? target.x : 1770) * z
                    let y = (top + bottom) / 2 - (report ? target.y : 1846) * z
                    if let image = Self.terrain {
                        Image(uiImage: image)
                            .resizable()
                            .frame(width: 3600 * z, height: 3600 * z)
                            .position(x: x + 1800 * z, y: y + 1800 * z)
                            .blur(radius: sharing ? 1.5 : 0)
                            .accessibilityHidden(true)
                    }
                    if route {
                        SampleTrail(points: Self.points, x: x, y: y, zoom: z)
                    }
                    if route && !report {
                        Image(systemName: "mountain.2")
                            .frame(width: 34, height: 34)
                            .background(.white, in: Circle())
                            .shadow(color: .black.opacity(0.2), radius: 4, y: 2)
                            .overlay(alignment: .leading) {
                                caption("Malyovitsa Peak").padding(.leading, 48)
                            }
                            .position(x: x + 1609 * z, y: y + 2025 * z)
                    }
                    if !report && !sharing {
                        Image(systemName: "house")
                            .frame(width: 34, height: 34)
                            .background(.white, in: Circle())
                            .shadow(color: .black.opacity(0.2), radius: 4, y: 2)
                            .overlay(alignment: .trailing) {
                                caption("Malyovitsa Hut").padding(.trailing, 40)
                            }
                            .position(x: x + 1913 * z, y: y + 1482 * z)
                    }
                    if sharing {
                        ExchangeDemo()
                    } else {
                        let tint = route ? Color(red: 163/255, green: 69/255, blue: 11/255) : blue
                        Button(action: choose) {
                            Image(systemName: route ? "exclamationmark.triangle" : "mountain.2")
                                .foregroundStyle(.white)
                                .frame(width: 46, height: 46)
                                .background(tint, in: Circle())
                                .overlay(Circle().strokeBorder(.white, lineWidth: 3))
                                .background(Circle().fill(tint.opacity(0.14)).padding(-7))
                                .shadow(color: .black.opacity(0.2), radius: 5, y: 3)
                                .overlay(alignment: .leading) {
                                    if !route { caption("Malyovitsa Peak").padding(.leading, 54) }
                                }
                        }
                        .buttonStyle(.plain)
                        .disabled(report)
                        .accessibilityHidden(report)
                        .accessibilityLabel(route ? "Hazard" : "Malyovitsa Peak")
                        .position(x: x + target.x * z, y: y + target.y * z)
                    }
                }
                .clipped()
                .ignoresSafeArea(edges: .top)
            }
            .overlay(alignment: .top) {
                HStack {
                    Button(action: back) {
                        Image(systemName: "chevron.left").frame(width: 44, height: 44)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Back")
                    .background {
                        if #available(iOS 26.0, *) {
                            Circle().fill(.clear).glassEffect(.regular.interactive(), in: Circle())
                        } else {
                            Circle().fill(.white.opacity(0.93))
                        }
                    }
                    Spacer()
                    Button(sharing ? "Close" : "Skip", action: skip)
                        .frame(minWidth: 44, minHeight: 44)
                        .buttonStyle(.plain)
                }
                .font(.subheadline.weight(.semibold))
                .overlay {
                    VStack(spacing: 8) {
                        Text("Sample hike").font(.system(size: 14, weight: .semibold))
                        HStack(spacing: 4) {
                            ForEach(0..<4) { index in
                                Capsule().fill(index < step ? blue : Color.black.opacity(0.18))
                                    .frame(width: 26, height: 4)
                            }
                        }
                    }
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel("Sample hike, step \(step) of 4")
                }
                .padding(.horizontal, 20)
                .padding(.top, 8)
                .padding(.bottom, 36)
                .background(LinearGradient(colors: [.white.opacity(0.6), .clear], startPoint: .top, endPoint: .bottom))
            }
            .foregroundStyle(Color(red: 14/255, green: 36/255, blue: 57/255))
    }

    private func caption(_ name: String) -> some View {
        Text(name).font(.system(size: 15, weight: .bold)).fixedSize()
            .shadow(color: .white, radius: 2)
            .shadow(color: .white, radius: 3)
    }
}

private struct ExchangeDemo: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var started = false
    @State private var delivered = false
    private let blue = Color(red: 20/255, green: 79/255, blue: 198/255)

    var body: some View {
        GeometryReader { proxy in
            let w = proxy.size.width
            let y = proxy.size.height / 2
            let complete = delivered || reduceMotion
            Color(red: 238/255, green: 246/255, blue: 250/255).opacity(0.33)
            Path { path in
                path.move(to: CGPoint(x: w * 0.313, y: y))
                path.addLine(to: CGPoint(x: w * 0.687, y: y))
            }
            .stroke(blue, style: StrokeStyle(lineWidth: 2, dash: [6, 4]))
            person("You", symbol: "location", sender: true)
                .position(x: w * 0.22, y: y)
            person("Nearby hiker", symbol: "person", sender: false)
                .position(x: w * 0.78, y: y)
            Image(systemName: "message")
                .foregroundStyle(blue)
                .frame(width: 34, height: 34)
                .background(.white, in: Circle())
                .shadow(color: .black.opacity(0.15), radius: 4, y: 2)
                .position(x: w * (reduceMotion ? 0.5 : started ? 0.63 : 0.37), y: y)
                .opacity(complete && !reduceMotion ? 0 : 1)
            HStack(spacing: 8) {
                Image(systemName: "exclamationmark.triangle")
                    .foregroundStyle(Color(red: 150/255, green: 67/255, blue: 8/255))
                Text("Loose rocks").font(.subheadline.weight(.semibold))
            }
            .padding(.horizontal, 14)
            .frame(height: 41)
            .background(.white, in: UnevenRoundedRectangle(topLeadingRadius: 16, bottomLeadingRadius: 16,
                                                         bottomTrailingRadius: 4, topTrailingRadius: 16))
            .shadow(color: .black.opacity(0.12), radius: 8, y: 3)
            .frame(maxWidth: .infinity, alignment: .trailing)
            .padding(.trailing, w * 0.06)
            .offset(y: y - 89 + (complete ? 0 : 8))
            .opacity(complete ? 1 : 0)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Sample exchange. A loose rocks report travels from you to a nearby hiker.")
        .onAppear {
            guard !reduceMotion else { return }
            withAnimation(.easeInOut(duration: 1.4)) { started = true }
            withAnimation(.easeOut(duration: 0.36).delay(1.1)) { delivered = true }
        }
    }

    private func person(_ label: String, symbol: String, sender: Bool) -> some View {
        Image(systemName: symbol)
            .font(.system(size: 19))
            .foregroundStyle(sender ? Color.white : Color(red: 16/255, green: 39/255, blue: 60/255))
            .frame(width: 48, height: 48)
            .background(sender ? blue : .white, in: Circle())
            .overlay(Circle().strokeBorder(.white, lineWidth: 3))
            .shadow(color: .black.opacity(0.2), radius: 8, y: 3)
            .overlay {
                Text(label).font(.system(size: 14, weight: .semibold)).fixedSize()
                    .shadow(color: .white, radius: 4).offset(y: 40)
            }
    }
}
