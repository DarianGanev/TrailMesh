import Foundation
import TrailMeshJSON

typealias MapJSON = JSONValue

struct StrictMapJSONParser {
    private var parser: StrictJSONParser

    init(_ input: Data) throws {
        parser = try StrictJSONParser(input, maxBytes: 8 * 1024 * 1024)
    }

    mutating func parse() throws -> MapJSON {
        try parser.parse()
    }
}
