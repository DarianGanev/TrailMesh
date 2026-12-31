import Foundation
import CryptoKit

private let relayDomain = Data("TrailMesh/relay/v1".utf8)
private let dayMS: Int64 = 86_400_000

private struct Parcel: Codable {
    let signed: Data
    var copies: UInt8
    var active = true
    var origin = false
    var replyTo: Data?

    var letter: Data { Data(signed.dropFirst(96)) }
    var id: Data { Data(SHA256.hash(data: letter)) }
    var target: Data { signed.subdata(in: 97..<129) }
    var expires: Int64 { signed.withUnsafeBytes { $0.loadUnaligned(fromByteOffset: 137, as: Int64.self).bigEndian } }

    func validate(_ now: Int64) throws {
        guard (322...1346).contains(signed.count), signed[96] == 1 else { throw MailboxError.invalidMessage }
        let created = signed.withUnsafeBytes { $0.loadUnaligned(fromByteOffset: 129, as: Int64.self).bigEndian }
        guard created >= 0, created <= now + 300_000, expires > now, expires - created == dayMS
        else { throw MailboxError.invalidMessage }
        let key = try Curve25519.Signing.PublicKey(rawRepresentation: signed.prefix(32))
        guard key.isValidSignature(signed[32..<96], for: relayDomain + letter) else { throw MailboxError.invalidMessage }
    }

    static func create(_ packet: Data, origin: Bool = false, replyTo: Data? = nil) throws -> Self {
        let key = Curve25519.Signing.PrivateKey()
        let signature = try key.signature(for: relayDomain + packet)
        return Self(signed: key.publicKey.rawRepresentation + signature + packet, copies: 8, origin: origin, replyTo: replyTo)
    }
}

@available(iOS 17, macOS 14, *)
final class PrivateRelay {
    private let file: URL
    private let key: SymmetricKey
    private let mailbox: PrivateMailbox
    private let chats: [(VerifiedContact, ConversationStore)]
    private var parcels: [Parcel] = []
    private var outgoing: [Data: (ConversationStore, Data)] = [:]
    private var tag: Data { mailbox.card.tag }
    private var peer: Data?
    private var known = Set<Data>()
    private var offered: [Data: Data] = [:]
    private var accepted: [Data: Data] = [:]
    private var committing: [Data: Data] = [:]
    private var remaining = 256

    init(directory: URL, key: SymmetricKey, mailbox: PrivateMailbox,
         chats: [(VerifiedContact, ConversationStore)], now: Int64) throws {
        self.file = directory.appendingPathComponent("private-relay.v1")
        self.key = key
        self.mailbox = mailbox
        self.chats = chats
        if FileManager.default.fileExists(atPath: file.path) {
            let box = try AES.GCM.SealedBox(combined: Data(contentsOf: file))
            let data = try AES.GCM.open(box, using: key, authenticating: relayDomain + tag)
            parcels = try JSONDecoder().decode([Parcel].self, from: data)
        }
        var pending: [Data: Data] = [:]
        for (_, chat) in chats {
            for item in try chat.load() {
                guard let packet = item.pending?.envelope, now - item.time < 2 * dayMS else { continue }
                let id = Data(SHA256.hash(data: packet))
                if item.status(at: now) != .expired { pending[id] = packet }
                outgoing[id] = (chat, item.id)
            }
        }
        parcels.removeAll { !$0.active || $0.expires <= now || ($0.origin && pending[$0.id] == nil) }
        for (id, packet) in pending {
            guard parcels.count < 128, parcels.filter({ $0.replyTo == nil }).count < 96 else { break }
            if parcels.contains(where: { $0.id == id }) { continue }
            parcels.append(try .create(packet, origin: true))
        }
        try save()
    }

    func hello(_ now: Int64) -> Data {
        var data = Data([0]) + tag
        for item in parcels where item.active && item.expires > now { data.append(item.id) }
        return data
    }

    func receive(_ frame: Data, now: Int64) throws -> [Data] {
        guard remaining > 0, let kind = frame.first else { throw MailboxError.invalidMessage }
        remaining -= 1
        if kind == 0 {
            guard peer == nil, (33...4129).contains(frame.count), frame.count % 32 == 1
            else { throw MailboxError.invalidMessage }
            peer = frame.subdata(in: 1..<33)
            for offset in stride(from: 33, to: frame.count, by: 32) {
                known.insert(frame.subdata(in: offset..<(offset + 32)))
            }
            return try offers(now)
        }
        guard peer != nil, frame.count >= 17 else { throw MailboxError.invalidMessage }
        let grant = frame.subdata(in: 1..<17)
        switch kind {
        case 1:
            guard (340...1364).contains(frame.count), [0, 1, 2, 4].contains(frame[17])
            else { throw MailboxError.invalidMessage }
            let item = Parcel(signed: Data(frame.dropFirst(18)), copies: frame[17], active: false)
            try item.validate(now)
            known.insert(item.id)
            if item.target == tag {
                guard item.copies == 0 else { throw MailboxError.invalidMessage }
                try deliver(item, now: now)
                return try offers(now)
            }
            guard item.copies > 0 else { throw MailboxError.invalidMessage }
            if accepted[grant] != item.id {
                guard parcels.count < 128, !parcels.contains(where: { $0.id == item.id }),
                      parcels.filter({ $0.replyTo == nil }).count < 96,
                      parcels.filter({ !$0.origin && $0.replyTo == nil }).count < 64 else { return [] }
                parcels.append(item)
                try save()
                accepted[grant] = item.id
            }
            return [Data([2]) + grant]
        case 2:
            guard frame.count == 17, let id = offered[grant] else { return [] }
            committing[grant] = id
            return [Data([3]) + grant]
        case 3:
            guard frame.count == 17, let id = accepted.removeValue(forKey: grant),
                  let index = parcels.firstIndex(where: { $0.id == id && $0.expires > now }) else { return [] }
            parcels[index].active = true
            try save()
            return [Data([4]) + grant]
        case 4:
            guard frame.count == 17, let id = committing.removeValue(forKey: grant) else { return [] }
            if let (chat, message) = outgoing[id] {
                try chat.record(id: message, event: .relayStored)
            }
            return []
        default: throw MailboxError.invalidMessage
        }
    }

    func offers(_ now: Int64) throws -> [Data] {
        guard let peer else { return [] }
        var frames: [Data] = []
        let order = parcels.indices.sorted { parcels[$0].target == peer && parcels[$1].target != peer }
        for index in order {
            if frames.count == 16 { break }
            let item = parcels[index]
            guard item.active, item.expires > now, !known.contains(item.id) else { continue }
            let direct = item.target == peer
            guard direct || (item.copies >= 2 && offered.count < 32) else { continue }
            let grant = try ReportAdvertisement.secureNonce()
            let count: UInt8 = direct ? 0 : item.copies / 2
            if !direct {
                parcels[index].copies -= count
                offered[grant] = item.id
            }
            // Persist uncertainty before releasing the offer, including across a process crash.
            if let (chat, message) = outgoing[item.id] {
                try chat.record(id: message, event: .confirmationLost)
            }
            known.insert(item.id)
            frames.append(Data([1]) + grant + Data([count]) + item.signed)
        }
        if !frames.isEmpty { try save() }
        return frames
    }

    private func deliver(_ item: Parcel, now: Int64) throws {
        guard !parcels.contains(where: { $0.replyTo == item.id }) else { return }
        for (contact, chat) in chats {
            if item.letter.count == 226 {
                guard let id = try? mailbox.receiptID(from: contact, envelope: item.letter, now: now) else { continue }
                guard let source = outgoing.first(where: { $0.value.1 == id })?.key else { return }
                try chat.confirm(id: id, receipt: item.letter, now: now)
                parcels.removeAll { $0.id == source }
                outgoing[source] = nil
            } else {
                guard parcels.count < 128 else { return }
                guard (try? mailbox.receive(from: contact, envelope: item.letter, now: now)) != nil else { continue }
                let receipt = try chat.receive(item.letter, now: now)
                parcels.append(try .create(receipt, replyTo: item.id))
            }
            try save()
            return
        }
    }

    private func save() throws {
        let plain = try JSONEncoder().encode(parcels)
        let box = try AES.GCM.seal(plain, using: key, authenticating: relayDomain + tag)
        guard let data = box.combined else { throw IdentityError.invalid }
        #if os(iOS)
        try data.write(to: file, options: [.atomic, .completeFileProtection])
        #else
        try data.write(to: file, options: .atomic)
        #endif
    }
}
