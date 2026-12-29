import CryptoKit
import Foundation

private let prefix = "trailmesh:contact:1:"

extension ContactCard {
    var qr: String { prefix + encoded.base64EncodedString() }

    init(qr: String) throws {
        guard qr.utf8.count == prefix.utf8.count + 216, qr.hasPrefix(prefix),
              let data = Data(base64Encoded: String(qr.dropFirst(prefix.count))) else {
            throw MailboxError.invalidCard
        }
        try self.init(data)
        guard self.qr == qr else { throw MailboxError.invalidCard }
    }
}

enum PairingError: String, Error {
    case own = "This is your own code."
    case duplicate = "This contact is already saved."
    case changed = "This contact’s code changed. Check with them in person, remove the old contact and scan again."
    case invalidName = "Enter a name up to 48 characters."
}

struct ContactBook {
    private struct Record: Codable {
        let signingKey: Data
        let encryptionKey: Data
        let tag: Data
        var cards: [String: Data]
    }

    private var record: Record
    let mailbox: PrivateMailbox
    private(set) var contacts: [String: VerifiedContact] = [:]

    init(saved: Data? = nil) throws {
        if let saved {
            record = try JSONDecoder().decode(Record.self, from: saved)
        } else {
            record = Record(signingKey: Curve25519.Signing.PrivateKey().rawRepresentation,
                            encryptionKey: Curve25519.KeyAgreement.PrivateKey().rawRepresentation,
                            tag: SymmetricKey(size: .bits256).withUnsafeBytes { Data($0) }, cards: [:])
        }
        mailbox = try PrivateMailbox(signer: ReportIdentity.messagingKey(record.signingKey),
                                     key: Curve25519.KeyAgreement.PrivateKey(rawRepresentation: record.encryptionKey),
                                     inboxTag: record.tag)
        for (name, data) in record.cards {
            let card = try ContactCard(data)
            contacts[name] = try VerifiedContact(card, comparedCode: card.fingerprint)
        }
    }

    func encoded() throws -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = .sortedKeys
        return try encoder.encode(record)
    }

    func check(_ card: ContactCard) throws {
        guard card.digest != mailbox.card.digest else { throw PairingError.own }
        for contact in contacts.values {
            if contact.card.digest == card.digest { throw PairingError.duplicate }
            if contact.card.encoded.prefix(33) == card.encoded.prefix(33) { throw PairingError.changed }
        }
    }

    mutating func add(_ card: ContactCard, named name: String, comparedCode: String) throws {
        try check(card)
        let label = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard (1...48).contains(label.utf16.count), label.rangeOfCharacter(from: .controlCharacters) == nil
        else { throw PairingError.invalidName }
        guard !contacts.keys.contains(where: { $0.caseInsensitiveCompare(label) == .orderedSame })
        else { throw PairingError.changed }
        contacts[label] = try VerifiedContact(card, comparedCode: comparedCode)
        record.cards[label] = card.encoded
    }

    mutating func remove(_ name: String) {
        contacts[name] = nil
        record.cards[name] = nil
    }
}

@MainActor
struct ContactStore {
    private let keychain = KeychainIdentityStore(service: "org.trailmesh.contacts.v1", account: "private")

    func load() throws -> ContactBook {
        let data = try keychain.load()
        let book = try ContactBook(saved: data)
        if data == nil { try keychain.saveNew(book.encoded()) }
        return book
    }

    func save(_ book: ContactBook, replacing previous: ContactBook) throws {
        guard try keychain.load() == previous.encoded() else { throw IdentityError.invalid }
        try keychain.update(book.encoded())
    }
}
