import CryptoKit
import Foundation
import XCTest
@testable import TrailMeshReports

@available(iOS 17, macOS 14, *)
final class ConversationStoreTests: XCTestCase {
    private let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    private let key = SymmetricKey(size: .bits256)

    override func setUpWithError() throws {
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: false)
    }

    override func tearDownWithError() throws {
        try FileManager.default.removeItem(at: folder)
    }

    private func store(_ owner: PrivateMailbox, _ peer: PrivateMailbox) throws -> ConversationStore {
        let contact = try VerifiedContact(peer.card, comparedCode: peer.card.fingerprint)
        return ConversationStore(directory: folder, key: key, mailbox: owner, contact: contact)
    }

    func testReopenAndConfirm() throws {
        let a = try ContactBook().mailbox
        let b = try ContactBook().mailbox
        let sender = try store(a, b)
        let recipient = try store(b, a)
        try sender.send("Среща до хижата", now: 100)
        let first = try XCTUnwrap(store(a, b).load().first)
        let envelope = try XCTUnwrap(first.pending?.envelope)
        XCTAssertEqual(first.status(at: 86_400_100), .expired)
        let receipt = try recipient.receive(envelope, now: 101)
        _ = try recipient.receive(envelope, now: 102)
        XCTAssertEqual(try store(b, a).load().map { $0.text }, [first.text])
        let second = try XCTUnwrap(sender.send("Next", now: 103).last)
        XCTAssertThrowsError(try sender.confirm(id: second.id, receipt: receipt, now: 104))
        try sender.confirm(id: first.id, receipt: receipt, now: 105)
        XCTAssertEqual(try store(a, b).load().compactMap { $0.delivery }, [.delivered, .pending])
        try sender.clear()
        XCTAssertTrue(try sender.load().isEmpty)
        XCTAssertEqual(try recipient.load().count, 1)
    }

    func testCorruptionAndCrossContactCopies() throws {
        let owner = try ContactBook().mailbox
        let chat = try store(owner, ContactBook().mailbox)
        XCTAssertThrowsError(try chat.send("   ", now: 100))
        try chat.send("Private trail note", now: 100)
        let file = try XCTUnwrap(FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil).first)
        var bytes = try Data(contentsOf: file)
        XCTAssertNil(bytes.range(of: Data("Private trail note".utf8)))
        let other = try store(owner, ContactBook().mailbox)
        try other.send("Another", now: 101)
        let files = try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)
        let copy = try XCTUnwrap(files.first { $0 != file })
        try bytes.write(to: copy)
        XCTAssertThrowsError(try other.load())
        bytes[19] ^= 1
        try bytes.write(to: file)
        XCTAssertThrowsError(try chat.send("Do not overwrite", now: 102))
        XCTAssertTrue(try Data(contentsOf: file) == bytes)
    }
}
