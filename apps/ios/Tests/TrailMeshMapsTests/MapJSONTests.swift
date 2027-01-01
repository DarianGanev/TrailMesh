import Foundation
import XCTest
@testable import TrailMeshMaps

final class MapJSONTests: XCTestCase {
    func testPlaceIndexSizeLimit() throws {
        var data = Data(repeating: 0x20, count: 8 * 1024 * 1024)
        XCTAssertNoThrow(try StrictMapJSONParser(data))
        data.append(0x20)
        XCTAssertThrowsError(try StrictMapJSONParser(data))
    }

    func testMapReaderRejectsDuplicateDecodedKeys() throws {
        var parser = try StrictMapJSONParser(Data(#"{"id":1,"i\u0064":2}"#.utf8))
        XCTAssertThrowsError(try parser.parse())
    }
}
