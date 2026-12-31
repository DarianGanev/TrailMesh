import CoreLocation
import Foundation
import Observation
import Network
import SwiftUI
import TrailMeshMaps
import TrailMeshReports

// Keep publication tied to the server the hiker chose.
private final class ReportRedirectPolicy: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest,
                    completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

struct OnlineReports: View {
    var publishID: String? = nil
    var refresh: () async -> Void = {}
    @AppStorage("reportNetwork") private var mode = "OFF"
    @AppStorage("reportServer") private var server = ""
    @State private var busy = false
    @State private var status = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Picker("Connection", selection: $mode) {
                Text("Offline only").tag("OFF")
                Text("Wi-Fi only").tag("WIFI")
                Text("Wi-Fi and mobile data").tag("ANY")
            }
            .pickerStyle(.menu)
            .disabled(busy)
            TextField("https://your-server", text: $server)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
                .keyboardType(.URL).textFieldStyle(.roundedBorder)
                .disabled(busy || mode == "OFF")
            Text(publishID == nil ? "Fetch up to 32 public reports. Nothing is uploaded." :
                "Anyone can read the location, time, note and signing key on this report. Only publish to a server you trust.")
                .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            Button(publishID == nil ? "Download recent reports" : "Publish this report") {
                Task { await transfer() }
            }
            .buttonStyle(AtlasActionStyle())
            .disabled(busy || mode == "OFF")
            if !status.isEmpty { Text(status).font(.subheadline) }
        }.padding(.vertical, 8)
    }

    private func wifiAvailable() async -> Bool {
        let monitor = NWPathMonitor()
        defer { monitor.cancel() }
        let paths = AsyncStream<Bool> { stream in
            monitor.pathUpdateHandler = { path in
                stream.yield(path.status == .satisfied && path.usesInterfaceType(.wifi) && !path.usesInterfaceType(.cellular))
                stream.finish()
            }
            monitor.start(queue: DispatchQueue(label: "TrailMesh.reportNetwork"))
        }
        for await available in paths { return available }
        return false
    }

    @MainActor private func transfer() async {
        let network = mode
        guard !busy, network == "WIFI" || network == "ANY" else { return }
        guard let origin = URLComponents(string: server.trimmingCharacters(in: .whitespacesAndNewlines)),
              origin.scheme == "https", !(origin.host ?? "").isEmpty,
              origin.user == nil, origin.password == nil, origin.query == nil, origin.fragment == nil,
              origin.path.isEmpty || origin.path == "/", let base = origin.url else {
            status = "Enter the HTTPS address of a TrailMesh server."
            return
        }
        busy = true
        defer { busy = false }
        status = "Connecting…"
        if network == "WIFI", !(await wifiAvailable()) {
            status = "Connect to Wi-Fi to continue."
            return
        }
        let config = URLSessionConfiguration.ephemeral
        config.allowsCellularAccess = network == "ANY"
        config.timeoutIntervalForRequest = 15
        config.timeoutIntervalForResource = 30
        config.urlCredentialStorage = nil
        config.httpCookieStorage = nil
        let session = URLSession(configuration: config, delegate: ReportRedirectPolicy(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        do {
            let db = try await ProductReportStorage.shared.repository()
            var request = URLRequest(url: base.appendingPathComponent("v1/reports"))
            if let publishID {
                guard try await db.isLocalReport(publishID),
                      let report = try await db.loadOutgoing(publishID, now: ExploreReports.now()) else {
                    status = "This report is no longer available."
                    return
                }
                request.httpMethod = "POST"
                request.httpBody = report.wire
                request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            }
            guard mode == network else { status = "Network settings changed. Try again."; return }
            let (bytes, response) = try await session.bytes(for: request)
            guard let http = response as? HTTPURLResponse,
                  http.value(forHTTPHeaderField: "TrailMesh-Feed") == "1" else {
                throw URLError(.badServerResponse)
            }
            let code = http.statusCode
            if publishID != nil {
                status = code == 200 || code == 201 ? "Published." : "Server declined the report."
                return
            }
            guard code == 200 else { throw URLError(.badServerResponse) }
            var body = Data()
            for try await byte in bytes {
                guard body.count < 350_000 else { throw URLError(.dataLengthExceedsMaximum) }
                body.append(byte)
            }
            let lines = [UInt8](body).split(separator: 10, maxSplits: 32)
            guard lines.count <= 32 else { throw URLError(.badServerResponse) }
            var saved = 0, rejected = 0
            for line in lines {
                guard let wire = Data(base64Encoded: Data(line)), (1...8192).contains(wire.count) else {
                    rejected += 1
                    continue
                }
                switch try await db.ingestOnline(wire, now: ExploreReports.now()) {
                case .stored: saved += 1
                case .duplicate: break
                case .rejected: rejected += 1
                }
            }
            status = "New reports saved: \(saved). Rejected: \(rejected)."
        } catch {
            status = publishID == nil ? "Download interrupted. Check the server and try again." :
                "Publication unconfirmed. Retry to check."
        }
        if publishID == nil { await refresh() }
    }
}
