#if os(iOS)
import SwiftUI
import CoreImage.CIFilterBuiltins
import AVFoundation

@available(iOS 17, *)
public struct PrivateContactsView: View {
    @Environment(\.dismiss) private var dismiss
    @State private var book: ContactBook?
    @State private var candidate: ContactCard?
    @State private var scanning = false
    @State private var name = ""
    @State private var removing: String?
    @State private var warning: String?
    private let store = ContactStore()

    private let radio: @MainActor () -> any ReportSessionRadio

    public init(radio: @escaping @MainActor () -> any ReportSessionRadio) {
        self.radio = radio
    }

    public var body: some View {
        NavigationStack {
            List {
                if let book {
                    if let candidate {
                        Section("Compare all five groups with the other phone") {
                            fingerprint(candidate)
                            TextField("Name on this phone", text: $name)
                            Button("Codes match · Save contact") {
                                save(book) {
                                    try $0.add(candidate, named: name, comparedCode: candidate.fingerprint)
                                }
                            }
                            .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                            Button("Cancel", role: .cancel) { self.candidate = nil }
                        }
                    } else {
                        Section {
                            Button { scan() } label: { Label("Scan a code", systemImage: "qrcode.viewfinder") }
                            NavigationLink {
                                myCode(book.mailbox.card)
                            } label: {
                                Label("Show my code", systemImage: "qrcode")
                            }
                        } footer: {
                            Text("Scan each other’s code in person. Names stay on this phone. Losing your keys can make past chats unreadable. There’s no cloud recovery.")
                        }
                        NavigationLink {
                            PrivateExchangeView(radio: radio)
                        } label: {
                            Label("Private exchange", systemImage: "antenna.radiowaves.left.and.right")
                        }
                        Section("Verified contacts") {
                            if book.contacts.isEmpty { Text("No contacts yet.").foregroundStyle(.secondary) }
                            ForEach(book.contacts.keys.sorted(), id: \.self) { label in
                                if let contact = book.contacts[label] {
                                    NavigationLink {
                                        PrivateChatView(name: label, book: book, contact: contact)
                                    } label: {
                                        Label(label, systemImage: "bubble.left")
                                    }
                                    .swipeActions {
                                        Button("Remove", role: .destructive) { removing = label }
                                    }
                                    .accessibilityAction(named: "Remove contact") { removing = label }
                                }
                            }
                        }
                    }
                } else {
                    Button("Reload contacts") { load() }
                }
            }
            .navigationTitle(candidate == nil ? "Private contacts" : "Verify contact")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
            .confirmationDialog("Remove \(removing ?? "")?", isPresented: .init(
                get: { removing != nil }, set: { if !$0 { removing = nil } }
            ), titleVisibility: .visible, presenting: removing) { label in
                Button("Remove contact", role: .destructive) {
                    if let book { save(book) { $0.remove(label) } }
                }
            } message: { _ in Text("History stays encrypted. Clear it in chat first to delete it. Reopening requires the same verified code.") }
            .alert("Private contacts", isPresented: .init(
                get: { warning != nil && !scanning }, set: { if !$0 { warning = nil } }
            )) { Button("OK") {} } message: { Text(warning ?? "") }
            .fullScreenCover(isPresented: $scanning) {
                ZStack(alignment: .bottom) {
                    ContactScanner { result in
                        scanning = false
                        guard let result else {
                            warning = "Camera unavailable. Check camera access in Settings and try again."
                            return
                        }
                        review(result)
                    }.ignoresSafeArea()
                    Button("Cancel") { scanning = false }.buttonStyle(.borderedProminent).padding()
                }
            }
        }
        .onAppear { if book == nil { load() } }
        .privacySensitive()
    }

    private func fingerprint(_ card: ContactCard) -> some View {
        Text(card.fingerprint).font(.body.monospaced().bold()).privacySensitive()
    }

    private func myCode(_ card: ContactCard) -> some View {
        ScrollView {
            VStack(spacing: 20) {
                if let image = qrImage(card) {
                    Image(uiImage: image).interpolation(.none).resizable().scaledToFit()
                        .padding(22).background(.white).frame(maxWidth: 340)
                        .accessibilityLabel("TrailMesh contact QR code")
                } else {
                    Text("Couldn’t display your code. Close this screen and try again.")
                }
                fingerprint(card)
                Text("Check that all five groups match on the other phone.").foregroundStyle(.secondary)
            }
            .padding().multilineTextAlignment(.center)
        }
        .navigationTitle("My contact code")
    }

    private func qrImage(_ card: ContactCard) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(card.qr.utf8)
        guard let output = filter.outputImage,
              let image = CIContext().createCGImage(output, from: output.extent) else { return nil }
        return UIImage(cgImage: image)
    }

    private func scan() {
        Task {
            if await AVCaptureDevice.requestAccess(for: .video) {
                scanning = true
            } else {
                warning = "Allow camera access for TrailMesh in Settings to scan a code."
            }
        }
    }

    private func review(_ value: String) {
        do {
            let card = try ContactCard(qr: value)
            guard let book else { return }
            try book.check(card)
            name = ""
            candidate = card
        } catch let error as PairingError {
            warning = error.rawValue
        } catch {
            warning = "Invalid TrailMesh code. Ask the other person to open Show my code."
        }
    }

    private func load() {
        do { book = try store.load() }
        catch { warning = "Couldn’t open contacts. Unlock your phone and try again." }
    }

    private func save(_ previous: ContactBook, change: (inout ContactBook) throws -> Void) {
        do {
            var next = previous
            try change(&next)
            try store.save(next, replacing: previous)
            book = next
            candidate = nil
        } catch let error as PairingError {
            warning = error.rawValue
        } catch {
            candidate = nil
            book = nil
            warning = "Couldn’t save changes. Reload contacts and try again."
        }
    }
}
#endif
