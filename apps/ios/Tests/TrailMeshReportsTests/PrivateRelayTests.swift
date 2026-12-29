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
        _ = try y.receive(offer, now: 101)
        try meet(relay.session(), recipient.session())
        XCTAssertTrue(try recipient.chats[0].1.load().isEmpty)
        try meet(sender.session(), recipient.session())
        XCTAssertEqual(try chat.load().first?.delivery, .delivered)
        XCTAssertEqual(try relay.session(86_400_100).hello(86_400_100).count, 33)
    }
}
