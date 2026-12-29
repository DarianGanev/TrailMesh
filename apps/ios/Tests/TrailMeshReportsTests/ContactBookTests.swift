import Foundation
import XCTest
@testable import TrailMeshReports

@available(iOS 17, macOS 14, *)
final class ContactBookTests: XCTestCase {
    func testReopenAndRemove() throws {
        var book = try ContactBook()
        let original = book.mailbox.card
        let peer = try ContactBook().mailbox
        let scanned = try ContactCard(qr: peer.card.qr)
        try book.add(scanned, named: " Иван ", comparedCode: peer.card.fingerprint)
        var loaded = try ContactBook(saved: book.encoded())
        XCTAssertTrue(loaded.mailbox.card.digest == original.digest)
        XCTAssertTrue(loaded.mailbox.card.fingerprint == original.fingerprint)
        let contact = try XCTUnwrap(loaded.contacts["Иван"])
        let pending = try loaded.mailbox.send(to: contact, text: "Meet at the hut", now: 100)
        let sender = try VerifiedContact(original, comparedCode: original.fingerprint)
        XCTAssertEqual(try peer.receive(from: sender, envelope: pending.envelope, now: 101).text, "Meet at the hut")
        loaded.remove("Иван")
        XCTAssertTrue(try ContactBook(saved: loaded.encoded()).contacts.isEmpty)
    }

    func testRejectConflicts() throws {
        var book = try ContactBook()
        let card = try ContactBook().mailbox.card
        XCTAssertThrowsError(try ContactCard(qr: String(card.qr.dropLast())))
        XCTAssertThrowsError(try book.check(book.mailbox.card))
        XCTAssertThrowsError(try book.add(card, named: "Ivan", comparedCode: "wrong"))
        try book.add(card, named: "Ivan", comparedCode: card.fingerprint)
        XCTAssertThrowsError(try book.check(card))
        let another = try ContactBook().mailbox.card
        XCTAssertThrowsError(try book.add(another, named: "ivan", comparedCode: another.fingerprint))
        XCTAssertEqual(book.contacts["Ivan"]?.card.digest, card.digest)
    }
}
