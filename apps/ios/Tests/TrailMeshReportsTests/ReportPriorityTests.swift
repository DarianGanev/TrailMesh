import Foundation
import GRDB
import XCTest
@testable import TrailMeshReports

final class ReportPriorityTests: XCTestCase {
    private let now: Int64 = 1_800_000_000_000
    private let area = RelevanceContext(manualArea: RelevanceArea(
        center: RelevancePoint(latitude: 0, longitude: 0), radius: 5_000))

    private func save(_ db: ReportRepository, _ category: String, _ status: String,
                      latitude: Int64 = 0) async throws -> String {
        let identity = try ReportIdentity.create(store: ExchangeMemoryKeyStore())
        let draft = ReportDraft(category: category, status: status, observedAt: now, latitude: latitude,
                                longitude: 0, accuracy: 1, note: "", expiresAt: now + 7_200_000, maxHops: 12)
        guard case let .stored(id) = try await db.author(draft, identity: identity, now: now)
        else { throw ExchangeWireError.malformed }
        return id
    }

    func testOnlineCopiesAreTerminalAndCannotDrainNearbyGrants() async throws {
        let db = try ReportRepository(path: ":memory:")
        let reader = try ReportRepository(path: ":memory:")
        let id = try await save(db, "trail", "icy")
        let outgoing = try await db.loadOutgoing(id, now: now)
        let wire = try XCTUnwrap(outgoing).wire
        let stored = try await reader.ingestOnline(wire, now: now)
        let local = try await db.isLocalReport(id)
        let remote = try await reader.isLocalReport(id)
        let terminal = try await reader.loadOutgoing(id, now: now)
        let duplicate = try await db.ingestOnline(wire, now: now)
        let retained = try await db.loadOutgoing(id, now: now)
        XCTAssertTrue(local)
        XCTAssertFalse(remote)
        XCTAssertEqual(stored, .stored(id))
        XCTAssertNil(terminal)
        XCTAssertEqual(duplicate, .duplicate(id))
        XCTAssertEqual(retained?.descriptor.hops, 12)
    }

    func testSplitPersistsWithoutConfirmation() async throws {
        let path = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: path) }
        let source = try ReportRepository(path: path.path)
        let id = try await save(source, "weather", "storm")
        let time = now
        let sent = try await source.selectedLoadOutgoing(id, clock: { time }, context: area)
        let offer = try XCTUnwrap(sent)
        XCTAssertEqual(offer.descriptor.hops, 4)
        let reopened = try ReportRepository(path: path.path)
        let second = try await reopened.selectedLoadOutgoing(id, clock: { time }, context: area)
        XCTAssertEqual(second?.descriptor.hops, 3)
        let reader = try ReportRepository(path: ":memory:")
        for hops in [3, 2, 1, 1] {
            _ = try await reader.ingestTransferred(offer.wire, offeredHops: 4, now: time)
            let next = try await reader.selectedLoadOutgoing(id, clock: { time }, context: area)
            XCTAssertEqual(next?.descriptor.hops, hops)
            XCTAssertEqual(next?.wire, offer.wire)
        }
    }

    func testLocalProximityIsOptional() async throws {
        let db = try ReportRepository(path: ":memory:")
        let near = try await save(db, "water", "dry")
        let far = try await save(db, "water", "dry", latitude: 300_000)
        let hazard = try await save(db, "trail", "blocked", latitude: 300_000)
        let plain = try await db.selectedInventoryPage(after: nil, limit: 8, now: now, context: area)
        var enabled = area
        enabled.prioritizeNear = true
        let ranked = try await db.selectedInventoryPage(after: nil, limit: 8, now: now, context: enabled)
        XCTAssertEqual(plain.priority[near], plain.priority[far])
        let nearRank = try XCTUnwrap(ranked.priority[near])
        XCTAssertGreaterThan(nearRank.score, try XCTUnwrap(ranked.priority[far]).score)
        XCTAssertTrue(try XCTUnwrap(ranked.priority[hazard]).warning)
    }

    func testOneWarningCanJumpAheadAcrossPages() {
        var order = OfferOrder()
        let items = ["ordinary", "storm", "ice"].map { ExchangeDescriptor(id: $0, total: 100, hops: 2) }
        var ranks = [
            "ordinary": OfferRank(age: 2_800_001),
            "storm": OfferRank(age: 100_000, warning: true),
            "ice": OfferRank(age: 90_000, warning: true),
        ]
        XCTAssertEqual(order.order(items, ranks: ranks), items)
        ranks["ordinary"] = OfferRank(age: 2_800_000)
        XCTAssertEqual(order.order(items, ranks: ranks), [items[1], items[0], items[2]])
        XCTAssertEqual(order.order(items, ranks: ranks), items)
    }

    func testReserveAdmitsWarningAtCapacity() async throws {
        let db = try ReportRepository(path: ":memory:")
        let reader = try ReportRepository(path: ":memory:")
        let time = now
        try await reader.database.write { db in
            try db.execute(sql: "WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<9999) INSERT INTO seen_ids SELECT printf('%064x',n), ?, 'stored' FROM seq", arguments: [time + 100_000])
        }
        let water = try await save(db, "water", "dry")
        let storm = try await save(db, "weather", "storm")
        let ordinary = try await db.selectedLoadOutgoing(water, clock: { time }, context: area)
        let warning = try await db.selectedLoadOutgoing(storm, clock: { time }, context: area)
        let refused = try await reader.ingestTransferred(XCTUnwrap(ordinary).wire, offeredHops: 4, now: time)
        let stored = try await reader.ingestTransferred(XCTUnwrap(warning).wire, offeredHops: 4, now: time)
        XCTAssertEqual(refused, .rejected(.quota))
        XCTAssertEqual(stored, .stored(storm))
    }

    func testGrantCanOnlyDecrease() async throws {
        let db = try ReportRepository(path: ":memory:")
        let local = Data(repeating: 1, count: 16)
        let peer = Data(repeating: 2, count: 16)
        let time = now
        let id = String(repeating: "ab", count: 32)
        for hops in [1, 3] {
            let session = ExchangeSession(store: db, nonce: local, generation: 1, wallClock: { time })
            _ = await session.start(elapsed: 0)
            let hello = ExchangeFrame(source: peer, destination: Data(repeating: 0, count: 16),
                                      body: .hello(features: 257, maxFrame: 16384, maxChunk: 1024))
            _ = await session.receive(try ExchangeWire.encode(hello), generation: 1, elapsed: 1)
            let item = ExchangeDescriptor(id: id, total: 100, hops: 2)
            let summary = ExchangeFrame(source: peer, destination: local,
                                        body: .summary(page: 0, more: false, entries: [item]))
            _ = await session.receive(try ExchangeWire.encode(summary), generation: 1, elapsed: 2)
            let grant = ExchangeDescriptor(id: id, total: 100, hops: hops)
            let offer = ExchangeFrame(source: peer, destination: local, body: .offer(transfer: 1, descriptor: grant))
            let replies = await session.receive(try ExchangeWire.encode(offer), generation: 1, elapsed: 3)
            if hops == 1 {
                XCTAssertTrue(replies.isEmpty)
            } else {
                let action = try XCTUnwrap(replies.first)
                XCTAssertEqual(try ExchangeWire.decode(action.bytes).body, .close(3))
            }
        }
    }

    func testPriorityRequiresNegotiation() async throws {
        let db = try ReportRepository(path: ":memory:")
        let first = try await save(db, "water", "dry")
        let second = try await save(db, "weather", "storm")
        let ids = [first, second].sorted()
        let local = Data(repeating: 1, count: 16)
        let peer = Data(repeating: 2, count: 16)
        let time = now
        for features: UInt32 in [1, 257] {
            let session = ExchangeSession(store: OrderedStore(db: db, preferred: ids[1]),
                                          nonce: local, generation: 1, wallClock: { time })
            _ = await session.start(elapsed: 0)
            let hello = ExchangeFrame(source: peer, destination: Data(repeating: 0, count: 16),
                                      body: .hello(features: features, maxFrame: 16384, maxChunk: 1024))
            _ = await session.receive(try ExchangeWire.encode(hello), generation: 1, elapsed: 1)
            let request = ExchangeFrame(source: peer, destination: local, body: .request(ids))
            let actions = await session.receive(try ExchangeWire.encode(request), generation: 1, elapsed: 2)
            let action = try XCTUnwrap(actions.first)
            guard case let .offer(_, descriptor) = try ExchangeWire.decode(action.bytes).body
            else { return XCTFail("Expected an offer") }
            XCTAssertEqual(descriptor.id, features == 1 ? ids[0] : ids[1])
        }
    }
}

private struct OrderedStore: ReportExchangeStore {
    let db: ReportRepository
    let preferred: String
    func inventoryPage(after: String?, limit: Int, now: Int64) async throws -> ExchangeInventoryPage {
        let page = try await db.inventoryPage(after: after, limit: limit, now: now)
        return ExchangeInventoryPage(entries: page.entries, nextCursor: page.nextCursor,
                                     hasMore: page.hasMore, priority: [preferred: OfferRank(age: 10)])
    }
    func currentIDs(_ ids: [String], now: Int64) async throws -> Set<String> {
        try await db.currentIDs(ids, now: now)
    }
    func loadOutgoing(_ id: String, clock: @Sendable () -> Int64) async throws -> ExchangeOutgoing? {
        try await db.loadOutgoing(id, clock: clock)
    }
    func ingestTransferred(_ wire: Data, offeredHops: Int, clock: @Sendable () -> Int64) async throws -> ReportStoreOutcome {
        try await db.ingestTransferred(wire, offeredHops: offeredHops, clock: clock)
    }
}
