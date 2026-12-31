import CryptoKit
import Foundation
import XCTest
@testable import TrailMeshReports

@available(iOS 17, macOS 14, *)
final class PrivateMailboxTests: XCTestCase {
    let now: Int64 = 1_800_000_000_000

    func testAndroidLetterOpensInCryptoKit() throws {
        // Generated with Tink using the same fixed test keys as PrivateMailboxTest.
        let card = try XCTUnwrap(Data(base64Encoded: "AYqI4910CfGV/VLbLTy6XXLKZwm/HZQSG/N0iAG0D29cc7LYt2qptTZgAyvI9di+46OuTjs6f9Sa3oH3NHo0qmgVFRUVFRUVFRUVFRUVFRUVFRUVFRUVFRUVFRUVFRUVFRcQ+fhA1si0dpBbL3v3mQfhVr8ci/qRC1W2/ijl6NHtBk01b1nl10+6mwxiI8nFpVLT3Z171DDDkLqp3m/6oQ4="))
        let envelope = try XCTUnwrap(Data(base64Encoded: "ARYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWAAABoxhcUAAAAAGjHYKsAGgTQxk8bwyqElAzmEJ0hSFQLj5Tsyas0QF92ytR5tJN+ZQFzgGRmUVmUd3LTyIYJ/Vr2prpfLoyO0hBtnCDxYYk9lZS+6UGT73kCD26yruhQA67FLX3M2sLBQQZOdAO5p7S8uP1iR4ivd248j1XPL/lfDl7knVzMIvp3MhbBN7dKSvbtXSUGMYyA+krAMOOs25i1ETeA0qvl/R27sc6CnWMvm8Cg1GazxM3pn0fNuCT0ragI+irTmSBP7vy5V4AVWqrEOeyJMZWM3hXXOE="))
        let alice = try VerifiedContact(ContactCard(card), comparedCode: "9E92 A4E6 8CC0 AD9A A0CF")
        let bob = try mailbox(2)
        let received = try bob.receive(from: alice, envelope: envelope, now: now)
        XCTAssertEqual(received.text, "Среща до хижата")
    }

    func testOnlyMatchingReceiptConfirmsDelivery() throws {
        let alice = try mailbox(1)
        let bob = try mailbox(2)
        let relay = try mailbox(3)
        let sender = try VerifiedContact(alice.card, comparedCode: alice.card.fingerprint)
        let recipient = try VerifiedContact(bob.card, comparedCode: bob.card.fingerprint)
        let first = try alice.send(to: recipient, text: "Meet at the hut", now: now)
        let second = try alice.send(to: recipient, text: "Meet at the hut", now: now)
        XCTAssertNotEqual(first.id, second.id)
        let received = try bob.receive(from: sender, envelope: first.envelope, now: now)
        let receipt = try bob.receipt(for: received, now: now)
        XCTAssertEqual(try alice.confirm(from: recipient, envelope: receipt, pending: first, now: now), .delivered)
        XCTAssertThrowsError(try alice.confirm(from: recipient, envelope: receipt, pending: second, now: now))
        XCTAssertThrowsError(try alice.receive(from: recipient, envelope: receipt, now: now))
        XCTAssertThrowsError(try relay.receive(from: sender, envelope: first.envelope, now: now))
        var changed = first.envelope
        changed[changed.count - 1] ^= 1
        XCTAssertThrowsError(try bob.receive(from: sender, envelope: changed, now: now))
    }

    func testContactChangeExpiryAndTextLimits() throws {
        let alice = try mailbox(1)
        let bob = try mailbox(2)
        var changed = bob.card.encoded
        changed[67] ^= 1
        XCTAssertThrowsError(try ContactCard(changed))
        XCTAssertThrowsError(try VerifiedContact(bob.card, comparedCode: alice.card.fingerprint))
        let sender = try VerifiedContact(alice.card, comparedCode: alice.card.fingerprint)
        let recipient = try VerifiedContact(bob.card, comparedCode: bob.card.fingerprint)
        let text = String(repeating: "я", count: 512)
        let pending = try alice.send(to: recipient, text: text, now: now)
        XCTAssertThrowsError(try alice.send(to: recipient, text: text + "я", now: now))
        XCTAssertEqual(try bob.receive(from: sender, envelope: pending.envelope, now: now + 86_399_999).text, text)
        XCTAssertThrowsError(try bob.receive(from: sender, envelope: pending.envelope, now: now + 86_400_000))
        XCTAssertThrowsError(try bob.receive(from: sender, envelope: pending.envelope, now: now - 300_001))
    }

    private func mailbox(_ index: UInt8) throws -> PrivateMailbox {
        let signer = try ReportIdentity.load(store: TestSeed(value: index))
        let key = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: Data(repeating: index + 10, count: 32))
        return try PrivateMailbox(signer: signer, key: key, inboxTag: Data(repeating: index + 20, count: 32))
    }
}

private struct TestSeed: IdentityKeyStore {
    let value: UInt8
    func load() throws -> Data? { Data(repeating: value, count: 32) }
    func saveNew(_ bytes: Data) throws { XCTFail("Read-only fixture") }
}
