import Foundation
import XCTest
@testable import TrailMeshReports

final class StrictJSONTests: XCTestCase {
    private func parse(_ text: String) throws -> ReportJSON {
        var parser = try StrictReportJSONParser(Data(text.utf8))
        return try parser.parse()
    }

    func testRejectsDuplicateDecodedKeysAndInvalidScalars() throws {
        XCTAssertThrowsError(try parse(#"{"name":1,"na\u006de":2}"#))
        XCTAssertThrowsError(try parse(#"{"name":"\ud800"}"#))
        XCTAssertThrowsError(try parse(#"{"name":"\udc00"}"#))
    }

    func testRejectsNumbersAndValuesOutsideTheProfile() throws {
        for text in ["1.0", "1e0", "true", "false", "9007199254740992", "01", "[0,]", "{\"a\":1,}"] {
            XCTAssertThrowsError(try parse(text), text)
        }
        XCTAssertThrowsError(try StrictReportJSONParser(Data([0xff])))
    }

    func testReportSizeLimitIncludesWhitespace() throws {
        var wire = Data("null".utf8)
        wire.append(Data(repeating: 0x20, count: 8192 - wire.count))
        var parser = try StrictReportJSONParser(wire)
        XCTAssertEqual(try parser.parse().canonical(), "null")
        wire.append(0x20)
        XCTAssertThrowsError(try StrictReportJSONParser(wire))
    }

    func testCanonicalizationUsesUtf16OrderAndPreservesUnicode() throws {
        let value = try parse("{\"\\u20ac\":\"e\\u0301\",\"\\r\":\"x\\n\",\"\\ud83d\\ude00\":0,\"a\":null}")
        XCTAssertEqual(value.canonical(), "{\"\\r\":\"x\\n\",\"a\":null,\"\u{20ac}\":\"e\u{301}\",\"\u{1f600}\":0}")
    }
}
