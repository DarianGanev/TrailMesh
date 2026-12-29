import Foundation

public struct PlaceForecast: Decodable, Sendable {
    private struct Hourly: Decodable, Sendable {
        let time: [Int]
        let temperature_2m: [Double]
        let precipitation_probability: [Double]
        let wind_speed_10m: [Double]
        let wind_gusts_10m: [Double]
    }

    private let hourly: Hourly

    public struct Hour: Sendable {
        public let time: Date
        public let temperature: Int
        public let precipitation: Int
        public let wind: Int
        public let gust: Int
    }

    public func remaining(at date: Date) -> [Hour] {
        let now = Int(date.timeIntervalSince1970)
        let count = hourly.time.count
        guard (1...12).contains(count), let start = hourly.time.first,
              start <= now, start > now - 43200,
              hourly.temperature_2m.count == count, hourly.precipitation_probability.count == count,
              hourly.wind_speed_10m.count == count, hourly.wind_gusts_10m.count == count else { return [] }
        var result: [Hour] = []
        for (index, time) in hourly.time.enumerated() {
            let temperature = hourly.temperature_2m[index]
            let precipitation = hourly.precipitation_probability[index]
            let wind = hourly.wind_speed_10m[index]
            let gust = hourly.wind_gusts_10m[index]
            guard time == start + index * 3600, (-100...70).contains(temperature),
                  (0...100).contains(precipitation), (0...500).contains(wind), (0...500).contains(gust) else { return [] }
            if time > now - 3600 {
                result.append(Hour(time: Date(timeIntervalSince1970: Double(time)),
                                   temperature: Int(floor(temperature + 0.5)), precipitation: Int(precipitation.rounded()),
                                   wind: Int(wind.rounded()), gust: Int(gust.rounded())))
            }
        }
        return result
    }
}
