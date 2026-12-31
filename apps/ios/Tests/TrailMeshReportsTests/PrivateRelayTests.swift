import Foundation
import CryptoKit
import XCTest
@testable import TrailMeshReports

@available(iOS 17, macOS 14, *)
final class PrivateRelayTests: XCTestCase {
    private let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)

    override func tearDownWithError() throws {
        try FileManager.default.removeItem(at: folder)
    }

    private struct Phone {
        let directory: URL
        let key = SymmetricKey(size: .bits256)
        let owner: PrivateMailbox
        var chats: [(VerifiedContact, ConversationStore)] = []

        init(_ folder: URL, owner: PrivateMailbox, peer: PrivateMailbox? = nil) throws {
            directory = folder.appendingPathComponent(UUID().uuidString)
            self.owner = owner
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            if let peer {
                let contact = try VerifiedContact(peer.card, comparedCode: peer.card.fingerprint)
                let chat = ConversationStore(directory: directory, key: key, mailbox: owner, contact: contact)
                chats = [(contact, chat)]
            }
        }

        func session(_ now: Int64 = 101) throws -> PrivateRelay {
            try PrivateRelay(directory: directory, key: key, mailbox: owner, chats: chats, now: now)
        }
    }

    private func meet(_ left: PrivateRelay, _ right: PrivateRelay) throws {
        var toLeft = [right.hello(101)]
        var toRight = [left.hello(101)]
        for _ in 0..<8 {
            let replies = try toLeft.flatMap { try left.receive($0, now: 101) }
            toLeft = try toRight.flatMap { try right.receive($0, now: 101) }
            toRight = replies
        }
    }

    func testRelayRestartsAndReceiptReturns() throws {
        let a = try ContactBook().mailbox
        let b = try ContactBook().mailbox
        let sender = try Phone(folder, owner: a, peer: b)
        let recipient = try Phone(folder, owner: b, peer: a)
        let relay = try Phone(folder, owner: ContactBook().mailbox)
        let chat = sender.chats[0].1
        try chat.send("Meet at the bridge", now: 100)
        try meet(sender.session(), relay.session())
        XCTAssertEqual(try chat.load().first?.delivery, .relayed)
        try meet(relay.session(), recipient.session())
        XCTAssertEqual(try recipient.chats[0].1.load().first?.text, "Meet at the bridge")
        try meet(relay.session(), sender.session())
        XCTAssertEqual(try chat.load().first?.delivery, .delivered)
        try meet(relay.session(), recipient.session())
        XCTAssertEqual(try recipient.chats[0].1.load().count, 1)
    }

    func testLostReceiptRetriesWithoutDuplicatingText() throws {
        let a = try ContactBook().mailbox
        let b = try ContactBook().mailbox
        let sender = try Phone(folder, owner: a, peer: b)
        let recipient = try Phone(folder, owner: b, peer: a)
        let chat = sender.chats[0].1
        try chat.send("First", now: 100)
        let x = try sender.session()
        let y = try recipient.session()
        XCTAssertEqual(try chat.load().first?.delivery, .pending)
        let offer = try XCTUnwrap(x.receive(y.hello(101), now: 101).first)
        _ = try y.receive(x.hello(101), now: 101)
        XCTAssertEqual(try y.receive(offer, now: 101).count, 1)
        XCTAssertEqual(try chat.load().first?.delivery, .unknown)
        try meet(sender.session(), recipient.session())
        XCTAssertEqual(try chat.load().first?.delivery, .delivered)
        XCTAssertEqual(try recipient.chats[0].1.load().count, 1)
    }

    func testLateReceiptResolvesExpiryWithoutForwarding() throws {
        let a = try ContactBook().mailbox
        let b = try ContactBook().mailbox
        let sender = try Phone(folder, owner: a, peer: b)
        let recipient = try Phone(folder, owner: b, peer: a)
        let chat = sender.chats[0].1
        try chat.send("Here", now: 100)
        let x = try sender.session()
        let y = try recipient.session()
        let offer = try XCTUnwrap(x.receive(y.hello(101), now: 101).first)
        _ = try y.receive(x.hello(101), now: 101)
        let reply = try XCTUnwrap(y.receive(offer, now: 200).first)
        let now: Int64 = 86_400_100
        let reopened = try sender.session(now)
        XCTAssertEqual(try chat.load().first?.status(at: now), .expired)
        XCTAssertEqual(reopened.hello(now).count, 33)
        XCTAssertTrue(try reopened.receive(y.hello(now), now: now).isEmpty)
        _ = try reopened.receive(reply, now: now)
        XCTAssertEqual(try chat.load().first?.status(at: now), .delivered)
    }

    func testCapacityReservesRoomForReceipts() throws {
        let a = try ContactBook().mailbox
        let b = try ContactBook().mailbox
        let sender = try Phone(folder, owner: a, peer: b)
        let recipient = try Phone(folder, owner: b, peer: a)
        let chat = sender.chats[0].1
        for index in 0..<97 { try chat.send("Queued \(index)", now: 100) }
        let x = try sender.session()
        XCTAssertEqual(x.hello(101).count, 33 + 96 * 32)
        try recipient.chats[0].1.send("Returning", now: 101)
        let y = try recipient.session()
        let offer = try XCTUnwrap(y.receive(x.hello(101), now: 101).first)
        _ = try x.receive(y.hello(101), now: 101)
        _ = try x.receive(offer, now: 101)
        XCTAssertEqual(x.hello(101).count, 33 + 97 * 32)
        XCTAssertEqual(try chat.load().last?.text, "Returning")
    }

    func testUncommittedGrantCannotForward() throws {
        let a = try ContactBook().mailbox
        let b = try ContactBook().mailbox
        let sender = try Phone(folder, owner: a, peer: b)
        let recipient = try Phone(folder, owner: b, peer: a)
        let relay = try Phone(folder, owner: ContactBook().mailbox)
        let chat = sender.chats[0].1
        try chat.send("Hello", now: 100)
        let x = try sender.session()
        let y = try relay.session()
        let offer = try XCTUnwrap(x.receive(y.hello(101), now: 101).first)
        _ = try y.receive(x.hello(101), now: 101)
        let stored = try XCTUnwrap(y.receive(offer, now: 101).first)
        var premature = stored
        premature[0] = 4
        XCTAssertTrue(try x.receive(premature, now: 101).isEmpty)
        XCTAssertEqual(try x.receive(stored, now: 101).first?.first, 3)
        XCTAssertEqual(try chat.load().first?.delivery, .unknown)
        try meet(relay.session(), recipient.session())
        XCTAssertTrue(try recipient.chats[0].1.load().isEmpty)
        try meet(sender.session(), recipient.session())
        XCTAssertEqual(try chat.load().first?.delivery, .delivered)
        XCTAssertEqual(try relay.session(86_400_100).hello(86_400_100).count, 33)
    }
}
