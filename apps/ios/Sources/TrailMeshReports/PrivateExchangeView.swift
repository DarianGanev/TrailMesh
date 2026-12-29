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
                Text("Start once and keep this screen open. TrailMesh automatically exchanges messages with nearby phones and carries encrypted packets for up to 24 hours.")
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
    private var schedule = EncounterSchedule()
    private var waiting: [String: Data] = [:]
    private var uptime: TimeInterval { ProcessInfo.processInfo.systemUptime }
    private var advertisement = Data()
    private var ticker: Task<Void, Never>?
    private(set) var status = "Stopped"
    var running: Bool { radio != nil }
    private var now: Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    func start(_ radio: any ReportSessionRadio) {
        guard !running else { return }
        do {
            advertisement = Data("TMP1|\(try ReportAdvertisement.secureID())".utf8)
            schedule = EncounterSchedule()
            self.radio = radio
            discover()
        } catch {
            stop("Couldn’t start a private session. Try again.")
        }
    }

    private func discover() {
        guard let radio else { return }
        do {
            let book = try ContactStore().load()
            let (folder, key) = try ConversationStore.storage()
            let chats = book.contacts.values.map { contact in
                (contact, ConversationStore(directory: folder, key: key, mailbox: book.mailbox, contact: contact))
            }
            relay = try PrivateRelay(directory: folder, key: key, mailbox: book.mailbox, chats: chats, now: now)
            epoch += 1
            watchEncounter(epoch)
            radio.delegate = self
            status = "Looking for nearby phones…"
            radio.start(advertisement: advertisement, epoch: epoch)
        } catch {
            stop("Couldn’t open the queue. Unlock your phone and check available storage.")
        }
    }

    private func retireLink() {
        epoch += 1
        ticker?.cancel()
        ticker = nil
        radio?.delegate = nil
        radio?.stop()
        relay = nil
        connected = false
        endpoint = nil
        waiting.removeAll()
    }

    func stop(_ message: String = "Stopped") {
        retireLink()
        radio = nil
        status = message
    }

    private func resumeDiscovery() {
        guard running else { return }
        schedule.finish(at: uptime)
        retireLink()
        status = "Looking for the next phone…"
        let generation = epoch
        ticker = Task { [weak self] in
            do { try await Task.sleep(for: .milliseconds(1500)) }
            catch { return }
            guard let self, self.epoch == generation else { return }
            self.discover()
        }
    }

    private func watchEncounter(_ generation: UInt64) {
        ticker = Task { [weak self] in
            while !Task.isCancelled {
                do { try await Task.sleep(for: .seconds(4)) }
                catch { return }
                guard let self, self.epoch == generation, let relay = self.relay else { return }
                if self.schedule.timedOut(at: self.uptime) { return self.resumeDiscovery() }
                self.connectNext()
                if self.connected {
                    do { try self.send(relay.offers(self.now)) }
                    catch { return self.stop("Couldn’t update the private queue. Try again.") }
                }
            }
        }
    }

    private func compatible(_ data: Data) -> Bool {
        data.count == 37 && data.starts(with: Data("TMP1|".utf8)) &&
        data.dropFirst(5).allSatisfy { (48...57).contains($0) || (97...102).contains($0) }
    }

    func radioFound(endpoint: String, advertisement: Data, epoch: UInt64) {
        guard epoch == self.epoch, self.endpoint == nil, compatible(advertisement), waiting.count < 64,
              self.advertisement.lexicographicallyPrecedes(advertisement) else { return }
        waiting[endpoint] = advertisement
        connectNext()
    }

    private func connectNext() {
        guard endpoint == nil, let next = waiting.first(where: { schedule.available($0.value, at: uptime) }) else { return }
        endpoint = next.key
        schedule.begin(next.value, at: uptime)
        status = "Connecting…"
        radio?.connect(endpoint: next.key, advertisement: advertisement, epoch: epoch)
    }

    func radioRequested(endpoint: String, advertisement: Data, epoch: UInt64) -> Bool {
        guard epoch == self.epoch, self.endpoint == nil, compatible(advertisement),
              advertisement.lexicographicallyPrecedes(self.advertisement) else { return false }
        self.endpoint = endpoint
        schedule.begin(advertisement, at: uptime)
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
        catch { resumeDiscovery() }
    }

    func radioReceived(_ bytes: Data, endpoint: String, epoch: UInt64) {
        guard radioMayVerify(endpoint: endpoint, epoch: epoch), connected, let relay else { return }
        schedule.activity(at: uptime)
        do { try send(relay.receive(bytes, now: now)) }
        catch { stop("Couldn’t complete exchange. Check storage and try again.") }
    }

    private func send(_ frames: [Data]) throws {
        guard let endpoint, let radio else { return }
        if !frames.isEmpty { schedule.activity(at: uptime) }
        for frame in frames {
            ticket += 1
            try radio.send(frame, endpoint: endpoint, ticket: ticket)
        }
    }

    func radioLost(endpoint: String, epoch: UInt64) {
        guard self.epoch == epoch else { return }
        waiting[endpoint] = nil
        if self.endpoint == endpoint && !connected { resumeDiscovery() }
    }

    func radioDisconnected(endpoint: String, epoch: UInt64) {
        if radioMayVerify(endpoint: endpoint, epoch: epoch) {
            resumeDiscovery()
        }
    }

    func radioSent(ticket: UInt64, succeeded: Bool, endpoint: String, epoch: UInt64) {
        if !succeeded && radioMayVerify(endpoint: endpoint, epoch: epoch) {
            resumeDiscovery()
        }
    }

    func radioUnavailable(epoch: UInt64) {
        if epoch == self.epoch { stop("Stop public Nearby sharing and check Bluetooth and permissions, then try again.") }
    }
}
#endif
