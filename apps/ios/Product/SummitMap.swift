import SwiftUI
import UIKit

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

struct SummitMap: View {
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
                    scene(size: proxy.size)
                }
                .clipped()
                .ignoresSafeArea(edges: .top)
            }
            .overlay(alignment: .top) { navigation }
            .foregroundStyle(Color(red: 14/255, green: 36/255, blue: 57/255))
    }

    private var navigation: some View {
        HStack {
            Button(action: back) {
                Image(systemName: "chevron.left").frame(width: 44, height: 44)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Back")
            .exploreGlass(in: Circle())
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
        .padding(.bottom, 36)
        .background(LinearGradient(colors: [.white.opacity(0.6), .clear], startPoint: .top, endPoint: .bottom))
    }

    @ViewBuilder
    private func scene(size: CGSize) -> some View {
        let w = size.width
        let h = size.height
        let top = min(140, h * 0.36)
        let bottom = h - 64
        let target = route && Self.points.indices.contains(284) ? Self.points[284] : CGPoint(x: 1609, y: 2025)
        let zoom: CGFloat = report ? 0.78 : min((bottom - top) / 714, (w - 128) / 355, 0.72)
        let z = max(w / 3200, h / 3200, zoom)
        let x = w / 2 - (report ? target.x : 1770) * z
        let midY = (top + bottom) / 2
        let y = report ? midY - target.y * z : max(top - 1482 * z, midY - 1846 * z)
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
            TourMountain(size: 20)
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
                Group {
                    if route {
                        Image(systemName: "exclamationmark.triangle")
                    } else {
                        TourMountain(size: 22)
                    }
                }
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
            .allowsHitTesting(!report)
            .accessibilityHidden(report)
            .accessibilityLabel(route ? "Hazard" : "Malyovitsa Peak")
            .position(x: x + target.x * z, y: y + target.y * z)
        }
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
