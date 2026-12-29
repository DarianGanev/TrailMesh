import Foundation
import CryptoKit

@available(iOS 17, macOS 14, *)
struct ChatMessage: Codable, Identifiable {
    let id: Data
    let time: Int64
    let text: String
    var delivery: MessageDelivery?
    var pending: PrivateMailbox.Pending?

    func status(at now: Int64) -> MessageDelivery? {
        now - time >= 86_400_000 ? delivery?.applying(.lifetimeEnded) : delivery
    }
}

@available(iOS 17, macOS 14, *)
struct ConversationStore {
    private let file: URL
    private let binding: Data
    private let key: SymmetricKey
    private let mailbox: PrivateMailbox
    private let contact: VerifiedContact
    private static let lock = NSLock()

    init(directory: URL, key: SymmetricKey, mailbox: PrivateMailbox, contact: VerifiedContact) {
        let binding = Data("TrailMesh/chat/v1".utf8) + mailbox.card.digest + contact.card.digest
        let filename = SHA256.hash(data: binding).map { String(format: "%02x", $0) }.joined()
        file = directory.appendingPathComponent(filename)
        self.binding = binding
        self.key = key
        self.mailbox = mailbox
        self.contact = contact
    }

    @MainActor
    static func open(book: ContactBook, contact: VerifiedContact) throws -> Self {
        let current = try ContactStore().load()
        guard current.mailbox.card.digest == book.mailbox.card.digest,
              current.contacts.values.contains(where: { $0.card.digest == contact.card.digest })
        else { throw MailboxError.invalidCard }
        let (folder, key) = try storage()
        return Self(directory: folder, key: key, mailbox: current.mailbox, contact: contact)
    }

    static func storage() throws -> (URL, SymmetricKey) {
        var folder = URL.applicationSupportDirectory.appendingPathComponent("PrivateChats", isDirectory: true)
        let keys = KeychainIdentityStore(service: "org.trailmesh.chat.v1", account: "history")
        let key: SymmetricKey
        if let saved = try keys.load() {
            guard saved.count == 32 else { throw IdentityError.invalid }
            key = SymmetricKey(data: saved)
        } else {
            guard !FileManager.default.fileExists(atPath: folder.path) else { throw IdentityError.missing }
            key = SymmetricKey(size: .bits256)
            try keys.saveNew(key.withUnsafeBytes { Data($0) })
        }
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var attributes = URLResourceValues()
        attributes.isExcludedFromBackup = true
        try folder.setResourceValues(attributes)
        return (folder, key)
    }

    func load() throws -> [ChatMessage] {
        let bytes: Data
        do {
            bytes = try Data(contentsOf: file)
        } catch CocoaError.fileReadNoSuchFile {
            return []
        }
        let box = try AES.GCM.SealedBox(combined: bytes)
        let plain = try AES.GCM.open(box, using: key, authenticating: binding)
        return try JSONDecoder().decode([ChatMessage].self, from: plain)
    }

    private func save(_ history: [ChatMessage]) throws {
        let data = try JSONEncoder().encode(history)
        let box = try AES.GCM.seal(data, using: key, authenticating: binding)
        guard let bytes = box.combined else { throw IdentityError.invalid }
        #if os(iOS)
        try bytes.write(to: file, options: [.atomic, .completeFileProtection])
        #else
        try bytes.write(to: file, options: .atomic)
        #endif
    }

    @discardableResult
    func send(_ text: String, now: Int64) throws -> [ChatMessage] {
        try Self.lock.withLock {
            guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                throw MailboxError.invalidMessage
            }
            var history = try load()
            let pending = try mailbox.send(to: contact, text: text, now: now)
            history.append(ChatMessage(id: pending.id, time: now, text: text, delivery: .pending, pending: pending))
            try save(history)
            return history
        }
    }

    func receive(_ envelope: Data, now: Int64) throws -> Data {
        try Self.lock.withLock {
            let item = try mailbox.receive(from: contact, envelope: envelope, now: now)
            var history = try load()
            if !history.contains(where: { $0.delivery == nil && $0.id == item.id }) {
                history.append(ChatMessage(id: item.id, time: now, text: item.text))
                try save(history)
            }
            return try mailbox.receipt(for: item, now: now)
        }
    }

    func confirm(id: Data, receipt: Data, now: Int64) throws {
        try Self.lock.withLock {
            var history = try load()
            guard let index = history.firstIndex(where: { $0.delivery != nil && $0.id == id })
            else { throw MailboxError.invalidReceipt }
            if history[index].delivery == .delivered { return }
            guard let pending = history[index].pending else { throw MailboxError.invalidReceipt }
            history[index].delivery = try mailbox.confirm(from: contact, envelope: receipt, pending: pending, now: now)
            history[index].pending = nil
            try save(history)
        }
    }

    func record(id: Data, event: MessageDelivery.Event) throws {
        switch event {
        case .confirmationLost, .relayStored: break
        default: throw MailboxError.invalidReceipt
        }
        try Self.lock.withLock {
            var history = try load()
            guard let index = history.firstIndex(where: { $0.delivery != nil && $0.id == id }),
                  let state = history[index].delivery else { return }
            let updated = state.applying(event)
            if updated != state {
                history[index].delivery = updated
                try save(history)
            }
        }
    }

    func clear() throws {
        try Self.lock.withLock {
            do { try FileManager.default.removeItem(at: file) }
            catch CocoaError.fileNoSuchFile { return }
        }
    }
}
