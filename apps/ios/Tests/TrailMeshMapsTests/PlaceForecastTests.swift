import XCTest
import TrailMeshMaps

final class PlaceForecastTests: XCTestCase {
    private let sample = """
    {"hourly":{"time":[3600,7200],"temperature_2m":[-3,2],"precipitation_probability":[20,80],
    "wind_speed_10m":[12,15],"wind_gusts_10m":[31,48]}}
    """

    func testRemainingHours() throws {
        let forecast = try JSONDecoder().decode(PlaceForecast.self, from: Data(sample.utf8))
        let hours = forecast.remaining(at: Date(timeIntervalSince1970: 7200))
        XCTAssertEqual(hours.count, 1)
        XCTAssertEqual(hours.first?.gust, 48)
        XCTAssertTrue(forecast.remaining(at: Date(timeIntervalSince1970: 10800)).isEmpty)
    }

    func testRejectsBrokenSeries() throws {
        for invalid in [("31,48", "31"), ("7200", "8000"), ("20,80", "20,130")] {
            let input = sample.replacingOccurrences(of: invalid.0, with: invalid.1)
            let forecast = try JSONDecoder().decode(PlaceForecast.self, from: Data(input.utf8))
            XCTAssertTrue(forecast.remaining(at: Date(timeIntervalSince1970: 3600)).isEmpty)
        }
    }
}
