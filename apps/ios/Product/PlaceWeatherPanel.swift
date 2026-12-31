import SwiftUI
import TrailMeshMaps
import TrailMeshReports
import UIKit

struct PlaceWeatherPanel: View {
    let place: Place
    let elevation: Int?
    @State private var mobile = false
    @State private var loading = false
    @State private var message = ""
    @State private var forecast: PlaceForecast?
    @State private var saved: Date?
    @State private var request: Task<Void, Never>?

    private var key: String {
        "weather.\(place.latE7).\(place.lonE7).\(elevation.map { String($0) } ?? "auto")"
    }

    var body: some View {
        DisclosureGroup("Weather forecast") {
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
                Toggle("Allow mobile data for this request", isOn: $mobile).disabled(loading)
                if !message.isEmpty { Text(message).font(.footnote) }
                Button(loading ? "Loading forecast…" : "Load 12-hour forecast") {
                    let allowed = mobile
                    mobile = false
                    loading = true
                    message = ""
                    request = Task { await refresh(allowed) }
                }.buttonStyle(.bordered).disabled(loading)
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
        .onDisappear {
            request?.cancel()
            loading = false
        }
    }

    private func refresh(_ allowed: Bool) async {
        defer { if !Task.isCancelled { loading = false } }
        let coordinates = "latitude=\(Double(place.latE7) / 1e7)&longitude=\(Double(place.lonE7) / 1e7)"
        let height = elevation.map { "&elevation=\($0)" } ?? ""
        let fields = "temperature_2m,precipitation_probability,wind_speed_10m,wind_gusts_10m"
        guard let url = URL(string: "https://api.open-meteo.com/v1/forecast?\(coordinates)\(height)&hourly=\(fields)&timeformat=unixtime&forecast_hours=12") else { return }
        let config = URLSessionConfiguration.ephemeral
        config.allowsCellularAccess = allowed
        config.timeoutIntervalForResource = 16
        let session = URLSession(configuration: config)
        defer { session.invalidateAndCancel() }
        do {
            let (data, response) = try await session.data(from: url)
            guard (response as? HTTPURLResponse)?.statusCode == 200, data.count <= 16384 else {
                throw URLError(.badServerResponse)
            }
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
}
