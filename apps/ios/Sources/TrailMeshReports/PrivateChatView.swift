#if os(iOS)
import SwiftUI

@available(iOS 17, *)
struct PrivateChatView: View {
    let name: String
    let book: ContactBook
    let contact: VerifiedContact
    @State private var store: ConversationStore?
    @State private var messages: [ChatMessage] = []
    @State private var draft = ""
    @State private var error: String?
    @State private var clearing = false
    @Environment(\.scenePhase) private var phase

    var body: some View {
        VStack(spacing: 0) {
            DisclosureGroup("End-to-end encrypted") {
                Text("Relays can’t read messages. Compare this code with \(name) in person.")
                Text(contact.card.fingerprint).font(.body.monospaced())
            }
            .font(.subheadline)
            .padding(.horizontal)
            Text("Open Private exchange in contacts to send and receive.")
                .font(.footnote).foregroundStyle(.secondary).padding(10)
            Divider()
            ScrollViewReader { reader in
                ScrollView {
                    LazyVStack(spacing: 14) {
                        ForEach(messages) { item in
                            bubble(item).id(item.id)
                        }
                    }
                    .padding()
                }
                .scrollDismissesKeyboard(.interactively)
                .overlay {
                    if messages.isEmpty && error == nil && store != nil {
                        ContentUnavailableView("No messages yet", systemImage: "bubble.left")
                    }
                }
                .onChange(of: messages.count, initial: true) {
                    if let id = messages.last?.id { reader.scrollTo(id, anchor: .bottom) }
                }
            }
            if let error {
                Text(error).font(.callout).padding(.horizontal)
                Button("Reload chat", action: load).padding(8)
            }
            Divider()
            HStack(alignment: .bottom) {
                TextField("Message", text: $draft, axis: .vertical)
                    .lineLimit(1...4).textFieldStyle(.roundedBorder)
                Button("Queue", action: send)
                    .buttonStyle(.borderedProminent)
                    .disabled(store == nil || draft.utf8.count > 1024 ||
                              draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            .padding(12)
            if draft.utf8.count > 900 {
                Text("\(draft.utf8.count) / 1024 bytes").font(.caption).padding(.bottom, 8)
            }
        }
        .navigationTitle(name)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            Button("Clear") { clearing = true }.disabled(messages.isEmpty || store == nil)
        }
        .confirmationDialog("Clear this chat?", isPresented: $clearing, titleVisibility: .visible) {
            Button("Clear chat", role: .destructive) {
                guard let store else { return }
                do {
                    try store.clear()
                    messages = []
                    error = nil
                } catch { self.error = "Couldn’t clear this chat." }
            }
        } message: {
            Text("Delete local messages and pending sends. Other phones may still have copies.")
        }
        .onAppear(perform: load)
        .privacySensitive()
        .blur(radius: phase == .active ? 0 : 20)
    }

    private func bubble(_ item: ChatMessage) -> some View {
        let outgoing = item.delivery != nil
        let date = Date(timeIntervalSince1970: Double(item.time) / 1000)
        return VStack(alignment: outgoing ? .trailing : .leading, spacing: 4) {
            Text(verbatim: item.text)
                .padding(.horizontal, 14).padding(.vertical, 10)
                .foregroundStyle(outgoing ? Color.white : Color.primary)
                .background(outgoing ? Color(red: 0.086, green: 0.306, blue: 0.78) : Color(uiColor: .secondarySystemBackground),
                            in: RoundedRectangle(cornerRadius: 18))
            TimelineView(.periodic(from: .now, by: 30)) { tick in
                let state = item.status(at: Int64(tick.date.timeIntervalSince1970 * 1000))
                Text("\(date.formatted(date: .abbreviated, time: .shortened)) · \(label(state))")
                    .font(.caption).foregroundStyle(.secondary)
            }
        }
        .padding(outgoing ? .leading : .trailing, 36)
        .frame(maxWidth: .infinity, alignment: outgoing ? .trailing : .leading)
    }

    private func label(_ status: MessageDelivery?) -> String {
        switch status {
        case nil: "Received"
        case .pending: "Pending · On this phone"
        case .relayed: "Relayed · Awaiting receipt"
        case .unknown: "Delivery unknown · Retry in Private exchange"
        case .expired: "Expired · Forwarding stopped"
        case .delivered: "Delivered"
        }
    }

    private func load() {
        do {
            let opened = try ConversationStore.open(book: book, contact: contact)
            messages = try opened.load()
            store = opened
            error = nil
        } catch {
            store = nil
            self.error = "Couldn’t open this chat. Unlock your phone and check the contact."
        }
    }

    private func send() {
        guard let store else { return }
        do {
            messages = try store.send(draft, now: Int64(Date().timeIntervalSince1970 * 1000))
            draft = ""
            error = nil
        } catch { self.error = "Couldn’t save this message. Your draft is still here." }
    }
}
#endif
