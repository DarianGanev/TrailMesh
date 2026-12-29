#if os(iOS)
import SwiftUI

@available(iOS 17, *)
struct PrivateExchangeView: View {
    let radio: @MainActor () -> any ReportSessionRadio
    @Environment(\.scenePhase) private var phase
    @State private var session = PrivateExchange()

    var body: some View {
        Form {
            Section {
                Text("Keep this screen open on each phone. Exchange queued messages and carry encrypted packets for other hikers for up to 24 hours.")
                Text("Nearby phones can recognize your inbox tag across encounters. Public reports stay separate.")
            }
            Section {
                Text(session.status)
                if session.running {
                    Button("Stop exchange", role: .destructive) { session.stop() }
                } else {
                    Button("Start exchange") { session.start(radio()) }
                }
            }
        }
        .navigationTitle("Private exchange")
        .navigationBarTitleDisplayMode(.inline)
        .onDisappear { session.stop() }
        .onChange(of: phase) {
            if phase == .background { session.stop() }
        }
    }
}

@available(iOS 17, *)
@MainActor @Observable
private final class PrivateExchange: ReportSessionRadioDelegate {
    private var radio: (any ReportSessionRadio)?
    private var relay: PrivateRelay?
    private var epoch: UInt64 = 0
    private var ticket: UInt64 = 0
    private var endpoint: String?
    private var connected = false
    private var advertisement = Data()
    private var ticker: Task<Void, Never>?
    private(set) var status = "Stopped"
    var running: Bool { radio != nil }
    private var now: Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    func start(_ radio: any ReportSessionRadio) {
        guard !running else { return }
        do {
            let book = try ContactStore().load()
            let (folder, key) = try ConversationStore.storage()
            let chats = book.contacts.values.map { contact in
                (contact, ConversationStore(directory: folder, key: key, mailbox: book.mailbox, contact: contact))
            }
            relay = try PrivateRelay(directory: folder, key: key, mailbox: book.mailbox, chats: chats, now: now)
            advertisement = Data("TMP1|\(try ReportAdvertisement.secureID())".utf8)
            epoch += 1
            self.radio = radio
            radio.delegate = self
            status = "Looking for nearby phones…"
            radio.start(advertisement: advertisement, epoch: epoch)
        } catch {
            stop("Couldn’t open the queue. Unlock your phone and check available storage.")
        }
    }

    func stop(_ message: String = "Stopped") {
        epoch += 1
        ticker?.cancel()
        ticker = nil
        radio?.delegate = nil
        radio?.stop()
        radio = nil
        relay = nil
        connected = false
        endpoint = nil
        status = message
    }

    private func compatible(_ data: Data) -> Bool {
        data.count == 37 && data.starts(with: Data("TMP1|".utf8)) &&
        data.dropFirst(5).allSatisfy { (48...57).contains($0) || (97...102).contains($0) }
    }

    func radioFound(endpoint: String, advertisement: Data, epoch: UInt64) {
        guard epoch == self.epoch, self.endpoint == nil, compatible(advertisement),
              self.advertisement.lexicographicallyPrecedes(advertisement) else { return }
        self.endpoint = endpoint
        radio?.connect(endpoint: endpoint, advertisement: self.advertisement, epoch: epoch)
    }

    func radioRequested(endpoint: String, advertisement: Data, epoch: UInt64) -> Bool {
        guard epoch == self.epoch, self.endpoint == nil, compatible(advertisement),
              advertisement.lexicographicallyPrecedes(self.advertisement) else { return false }
        self.endpoint = endpoint
        return true
    }

    func radioMayVerify(endpoint: String, epoch: UInt64) -> Bool {
        self.endpoint == endpoint && self.epoch == epoch && running
    }

    func radioConnected(endpoint: String, epoch: UInt64) {
        guard radioMayVerify(endpoint: endpoint, epoch: epoch), !connected, let relay else { return }
        connected = true
        status = "Connected · Check chats for delivery status."
        do { try send([relay.hello(now)]) }
        catch { return stop("Couldn’t exchange messages. Try again.") }
        ticker = Task { [weak self] in
            while !Task.isCancelled {
                do {
                    try await Task.sleep(for: .seconds(4))
                    guard let self, self.epoch == epoch else { return }
                    try self.send(relay.offers(self.now))
                } catch is CancellationError { return }
                catch { self?.stop("Exchange interrupted. Try again."); return }
            }
        }
    }

    func radioReceived(_ bytes: Data, endpoint: String, epoch: UInt64) {
        guard radioMayVerify(endpoint: endpoint, epoch: epoch), connected, let relay else { return }
        do { try send(relay.receive(bytes, now: now)) }
        catch { stop("Couldn’t complete exchange. Check storage and try again.") }
    }

    private func send(_ frames: [Data]) throws {
        guard let endpoint, let radio else { return }
        for frame in frames {
            ticket += 1
            try radio.send(frame, endpoint: endpoint, ticket: ticket)
        }
    }

    func radioLost(endpoint: String, epoch: UInt64) {}

    func radioDisconnected(endpoint: String, epoch: UInt64) {
        if radioMayVerify(endpoint: endpoint, epoch: epoch) {
            stop("Phone disconnected. Start again for the next exchange.")
        }
    }

    func radioSent(ticket: UInt64, succeeded: Bool, endpoint: String, epoch: UInt64) {
        if !succeeded && radioMayVerify(endpoint: endpoint, epoch: epoch) {
            stop("Transfer interrupted. Try again.")
        }
    }

    func radioUnavailable(epoch: UInt64) {
        if epoch == self.epoch { stop("Stop public Nearby sharing and check Bluetooth and permissions, then try again.") }
    }
}
#endif
