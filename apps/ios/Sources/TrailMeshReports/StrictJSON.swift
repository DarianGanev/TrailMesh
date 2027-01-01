import Foundation
import TrailMeshJSON

typealias ReportJSON = JSONValue

struct StrictReportJSONParser {
    private var parser: StrictJSONParser

    init(_ input: Data) throws {
        parser = try StrictJSONParser(input, maxBytes: 8192)
    }

    mutating func parse() throws -> ReportJSON {
        try parser.parse()
    }

    mutating func parseCanonicalString() throws -> String {
        try parse().canonical()
    }
}
