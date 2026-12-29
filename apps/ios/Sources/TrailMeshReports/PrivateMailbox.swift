import CryptoKit
import Foundation

private let cardDomain = Data("TrailMesh/contact/v1".utf8)
private let letterDomain = Data("TrailMesh/letter/v1".utf8)
private let day: Int64 = 86_400_000
private let headerSize = 49
private let overhead = headerSize + 48 + 64 + 65

enum MailboxError: Error {
    case invalidCard, fingerprintMismatch, invalidMessage, invalidReceipt
}

struct ContactCard {
    let encoded: Data
    let digest: Data
    fileprivate let identity: Curve25519.Signing.PublicKey
    fileprivate let encryptionKey: Curve25519.KeyAgreement.PublicKey
    var tag: Data { encoded.subdata(in: 65..<97) }

    var fingerprint: String {
        stride(from: 0, to: 10, by: 2).map { index in
            String(format: "%02X%02X", digest[index], digest[index + 1])
        }.joined(separator: " ")
    }

    init(_ data: Data) throws {
        guard data.count == 161, data.first == 1 else { throw MailboxError.invalidCard }
        let raw = Data(data)
        let signingKey = try Curve25519.Signing.PublicKey(rawRepresentation: raw[1..<33])
        let fields = cardDomain + raw.prefix(97)
        guard signingKey.isValidSignature(raw.suffix(64), for: fields) else { throw MailboxError.invalidCard }
        identity = signingKey
        encryptionKey = try Curve25519.KeyAgreement.PublicKey(rawRepresentation: raw[33..<65])
        digest = Data(SHA256.hash(data: fields))
        encoded = raw
    }
}

struct VerifiedContact {
    let card: ContactCard

    init(_ card: ContactCard, comparedCode: String) throws {
        guard comparedCode == card.fingerprint else { throw MailboxError.fingerprintMismatch }
        self.card = card
    }
}

struct PrivateMailbox {
    let card: ContactCard
    private let signer: ReportIdentity
    private let key: Curve25519.KeyAgreement.PrivateKey

    init(signer: ReportIdentity, key: Curve25519.KeyAgreement.PrivateKey, inboxTag: Data) throws {
        guard inboxTag.count == 32 else { throw MailboxError.invalidCard }
        let fields = Data([1]) + signer.publicKey + key.publicKey.rawRepresentation + inboxTag
        self.card = try ContactCard(fields + signer.sign(cardDomain + fields))
        self.signer = signer
        self.key = key
    }

    struct Pending: Codable {
        let envelope: Data
        let id: Data
        fileprivate let recipient: Data
        fileprivate let secret: Data
    }

    struct Received {
        let text: String
        let id: Data
        fileprivate let sender: VerifiedContact
        fileprivate let secret: Data
    }
}

@available(iOS 17, macOS 14, *)
extension PrivateMailbox {
    private var suite: HPKE.Ciphersuite { .Curve25519_SHA256_ChachaPoly }

    func send(to contact: VerifiedContact, text: String, now: Int64) throws -> Pending {
        guard (1...1024).contains(text.utf8.count) else { throw MailboxError.invalidMessage }
        let id = randomBytes()
        let secret = randomBytes()
        let body = Data([1]) + id + secret + Data(text.utf8)
        let envelope = try seal(body, to: contact.card, now: now)
        return Pending(envelope: envelope, id: id, recipient: contact.card.digest, secret: secret)
    }

    func receive(from contact: VerifiedContact, envelope: Data, now: Int64) throws -> Received {
        let body = try open(envelope, from: contact.card, now: now)
        guard body.first == 1, body.count > 65,
              let text = String(data: body.dropFirst(65), encoding: .utf8) else { throw MailboxError.invalidMessage }
        return Received(text: text, id: body.subdata(in: 1..<33), sender: contact, secret: body.subdata(in: 33..<65))
    }

    func receipt(for message: Received, now: Int64) throws -> Data {
        try seal(Data([2]) + message.id + message.secret, to: message.sender.card, now: now)
    }

    func receiptID(from contact: VerifiedContact, envelope: Data, now: Int64) throws -> Data {
        let body = try open(envelope, from: contact.card, now: now)
        guard body.count == 65, body.first == 2 else { throw MailboxError.invalidReceipt }
        return body.subdata(in: 1..<33)
    }

    func confirm(from contact: VerifiedContact, envelope: Data, pending: Pending, now: Int64) throws -> MessageDelivery {
        guard contact.card.digest == pending.recipient else { throw MailboxError.invalidReceipt }
        let body = try open(envelope, from: contact.card, now: now)
        let expected = Data([2]) + pending.id + pending.secret
        guard body.count == expected.count, SymmetricKey(data: body) == SymmetricKey(data: expected) else {
            throw MailboxError.invalidReceipt
        }
        return MessageDelivery.pending.applying(.verifiedRecipientReceipt)
    }

    private func randomBytes() -> Data {
        SymmetricKey(size: .bits256).withUnsafeBytes { Data($0) }
    }

    private func seal(_ body: Data, to contact: ContactCard, now: Int64) throws -> Data {
        guard now >= 0, now <= Int64.max - day else { throw MailboxError.invalidMessage }
        var header = Data([1]) + contact.tag
        for time in [now, now + day] {
            header.append(withUnsafeBytes(of: time.bigEndian) { Data($0) })
        }
        let binding = letterDomain + header + card.digest + contact.digest
        let signed = try signer.sign(binding + body) + body
        var sender = try HPKE.Sender(recipientKey: contact.encryptionKey, ciphersuite: suite, info: header)
        let ciphertext = try sender.seal(signed)
        return header + sender.encapsulatedKey + ciphertext
    }

    private func open(_ envelope: Data, from contact: ContactCard, now: Int64) throws -> Data {
        guard (overhead...(overhead + 1024)).contains(envelope.count), now >= 0 else {
            throw MailboxError.invalidMessage
        }
        let header = Data(envelope.prefix(headerSize))
        let created = header.withUnsafeBytes { $0.loadUnaligned(fromByteOffset: 33, as: Int64.self).bigEndian }
        let expires = header.withUnsafeBytes { $0.loadUnaligned(fromByteOffset: 41, as: Int64.self).bigEndian }
        guard header.first == 1, header[1..<33] == card.tag, created >= 0, created - now <= 300_000,
              expires > now, expires > created, expires - created <= day else { throw MailboxError.invalidMessage }
        let encrypted = envelope.dropFirst(headerSize)
        var recipient = try HPKE.Recipient(privateKey: key, ciphersuite: suite, info: header,
                                           encapsulatedKey: Data(encrypted.prefix(32)))
        let signed = try recipient.open(encrypted.dropFirst(32))
        let body = Data(signed.dropFirst(64))
        let binding = letterDomain + header + contact.digest + card.digest
        guard contact.identity.isValidSignature(signed.prefix(64), for: binding + body) else {
            throw MailboxError.invalidMessage
        }
        return body
    }
}
