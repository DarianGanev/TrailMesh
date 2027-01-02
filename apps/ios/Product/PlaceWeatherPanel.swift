import SwiftUI
import TrailMeshMaps
import TrailMeshReports
import UIKit

struct PlaceWeatherPanel: View {
    let place: Place
    let elevation: Int?
    @AppStorage("internet") private var mode = "OFF"
    @State private var loading = false
    @State var expanded = false
    @State private var message = ""
    @State private var forecast: PlaceForecast?
    @State private var saved: Date?
    @State private var request: Task<Void, Never>?

    private var key: String {
        "weather.\(place.latE7).\(place.lonE7).\(elevation.map { String($0) } ?? "auto")"
    }

    var body: some View {
        DisclosureGroup("Weather forecast", isExpanded: $expanded) {
            VStack(alignment: .leading, spacing: 12) {
                TimelineView(.periodic(from: .now, by: 60)) { tick in
                    let hours = forecast?.remaining(at: tick.date) ?? []
                    if let saved, !hours.isEmpty {
                        Text("Saved \(saved.formatted(date: .abbreviated, time: .shortened)) · phone time")
                            .font(.footnote).foregroundStyle(AtlasStyle.muted)
                        ScrollView(.horizontal) {
                            HStack(spacing: 18) {
                                ForEach(hours, id: \.time) { hour in
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(hour.time, style: .time).foregroundStyle(AtlasStyle.muted)
                                        Text("\(hour.temperature)°C").font(.headline)
                                        Text("Precip. \(hour.precipitation)%")
                                        Text("Wind \(hour.wind) km/h")
                                        Text("Gusts \(hour.gust) km/h")
                                    }.font(.footnote).accessibilityElement(children: .combine)
                                }
                            }.padding(.bottom, 6)
                        }
                    } else {
                        Text("No forecast saved for these hours.").foregroundStyle(AtlasStyle.muted)
                    }
                }
                Text("Mountain forecasts are estimates. Loading sends this place’s coordinates and available elevation to Open-Meteo.")
                    .font(.footnote).foregroundStyle(AtlasStyle.muted)
                if mode == "OFF" {
                    Text("Enable Internet access in Settings for updates.").font(.footnote)
                }
                if !message.isEmpty { Text(message).font(.footnote) }
                Button(loading ? "Loading forecast…" : "Load 12-hour forecast") {
                    let allowed = mode == "ANY"
                    loading = true
                    message = ""
                    request = Task { await refresh(allowed) }
                }.buttonStyle(.bordered).disabled(loading || mode == "OFF")
                Link("Weather by Open-Meteo ↗", destination: URL(string: "https://open-meteo.com/")!)
                    .frame(minHeight: 44)
            }.font(.subheadline).padding(.vertical, 8)
        }
        .frame(minHeight: 44)
        .onAppear {
            let cache = UserDefaults.standard.dictionary(forKey: key)
            saved = cache?["date"] as? Date
            if let data = cache?["data"] as? Data {
                forecast = try? JSONDecoder().decode(PlaceForecast.self, from: data)
            }
        }
        .task(id: mode) {
            guard mode == "ANY" || mode == "WIFI", !loading,
                  Date().timeIntervalSince(saved ?? .distantPast) > 1800 else { return }
            loading = true
            await refresh(mode == "ANY")
        }
        .onDisappear {
            request?.cancel()
            loading = false
        }
    }

    private func refresh(_ allowed: Bool) async {
        defer { if !Task.isCancelled { loading = false } }
        do {
            let data = try await Self.download(place, elevation: elevation, mobile: allowed)
            let updated = try JSONDecoder().decode(PlaceForecast.self, from: data)
            let date = Date()
            guard !updated.remaining(at: date).isEmpty else { throw URLError(.cannotParseResponse) }
            try Task.checkCancellation()
            UserDefaults.standard.set(["date": date, "data": data] as [String: Any], forKey: key)
            forecast = updated
            saved = date
        } catch {
            if Task.isCancelled { return }
            message = allowed ? "Forecast unavailable. Try again later." : "Forecast unavailable. Check Wi-Fi or allow mobile data."
        }
    }

    static func download(_ place: Place, elevation: Int?, mobile: Bool) async throws -> Data {
        let coordinates = "latitude=\(Double(place.latE7) / 1e7)&longitude=\(Double(place.lonE7) / 1e7)"
        let height = elevation.map { "&elevation=\($0)" } ?? ""
        let fields = "temperature_2m,precipitation_probability,wind_speed_10m,wind_gusts_10m"
        guard let url = URL(string: "https://api.open-meteo.com/v1/forecast?\(coordinates)\(height)&hourly=\(fields)&timeformat=unixtime&forecast_hours=12") else { throw URLError(.badURL) }
        let config = URLSessionConfiguration.ephemeral
        config.allowsCellularAccess = mobile
        config.timeoutIntervalForResource = 16
        let session = URLSession(configuration: config)
        defer { session.invalidateAndCancel() }
        let (data, response) = try await session.data(from: url)
        guard (response as? HTTPURLResponse)?.statusCode == 200, data.count <= 16384 else {
            throw URLError(.badServerResponse)
        }
        return data
    }
}

struct MapWeatherBadge: View {
    let point: MapPoint
    @AppStorage("internet") private var mode = "OFF"
    @State private var temperature: Int?
    @State private var details = false

    var body: some View {
        Group {
            if let temperature {
                Button { details = true } label: {
                    Label("\(temperature)°", systemImage: "thermometer.medium")
                        .font(.subheadline.bold()).padding(.horizontal, 12).frame(height: 44)
                        .exploreGlass(in: Capsule())
                }
                .buttonStyle(.plain)
            } else { Color.clear.frame(width: 1, height: 1).allowsHitTesting(false) }
        }
        .task(id: "\(point.latE7):\(point.lonE7):\(mode)") {
            temperature = nil
            guard mode == "WIFI" || mode == "ANY" else { return }
            try? await Task.sleep(for: .milliseconds(800))
            guard !Task.isCancelled else { return }
            let place = Place(mapSymbol: "Map center", at: point)
            let key = "weather.\(point.latE7).\(point.lonE7).auto"
            while !Task.isCancelled {
                let cache = UserDefaults.standard.dictionary(forKey: key)
                let age = Date().timeIntervalSince(cache?["date"] as? Date ?? .distantPast)
                if (0..<1800).contains(age), let data = cache?["data"] as? Data,
                   let forecast = try? JSONDecoder().decode(PlaceForecast.self, from: data) {
                    temperature = forecast.remaining(at: Date()).first?.temperature
                } else {
                    do {
                        let data = try await PlaceWeatherPanel.download(place, elevation: nil, mobile: mode == "ANY")
                        try Task.checkCancellation()
                        let forecast = try JSONDecoder().decode(PlaceForecast.self, from: data)
                        temperature = forecast.remaining(at: Date()).first?.temperature
                        UserDefaults.standard.set(["date": Date(), "data": data] as [String: Any], forKey: key)
                    } catch { temperature = nil }
                }
                try? await Task.sleep(for: .seconds(1800))
            }
        }
        .sheet(isPresented: $details) {
            AtlasSheet("Weather") {
                PlaceWeatherPanel(place: Place(mapSymbol: "Map center", at: point), elevation: nil, expanded: true)
            }
        }
    }
}
