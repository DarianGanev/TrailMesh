import CoreLocation
import Foundation
import Observation
import Network
import SwiftUI
import TrailMeshMaps
import TrailMeshReports

// A redirect must never forward a signed report to a different host.
private final class ReportRedirectPolicy: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest,
                    completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

struct OnlineReports: View {
    var automatic = false
    var publishID: String? = nil
    var refresh: () async -> Void = {}
    @AppStorage("internet") private var mode = "OFF"
    @State private var busy = false
    @State private var status = ""
    static let server: String = {
        guard let file = Bundle.main.url(forResource: "services", withExtension: "json", subdirectory: "guides"),
              let data = try? Data(contentsOf: file),
              let config = try? JSONDecoder().decode([String: String].self, from: data)
        else { return "" }
        return config["reportGateway"] ?? ""
    }()

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if Self.server.isEmpty {
                Text("Online reports aren’t available yet. Nearby works offline.")
            } else if mode == "OFF" {
                Text("Online reports are off. Change Internet access in Settings.")
            } else {
                if publishID != nil {
                    Text("Anyone can read the location, time, note and signing key on this report.")
                    Button("Publish this report") { Task { await transfer() } }
                        .buttonStyle(AtlasActionStyle())
                        .disabled(busy)
                }
                if !status.isEmpty { Text(status) }
            }
        }
        .font(.subheadline)
        .foregroundStyle(AtlasStyle.muted)
        .padding(.vertical, 8)
        .task(id: mode) {
            guard publishID == nil, !Self.server.isEmpty, mode != "OFF" else { return }
            repeat {
                await transfer()
                guard automatic, !Task.isCancelled else { return }
                try? await Task.sleep(for: .seconds(120))
            } while !Task.isCancelled
        }
    }

    private static func wifiAvailable() async -> Bool {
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
        guard !busy else { return }
        busy = true
        defer { busy = false }
        status = "Connecting…"
        status = await Self.exchange(publishID: publishID)
        if publishID == nil { await refresh() }
    }

    @MainActor static func exchange(publishID: String?) async -> String {
        let network = UserDefaults.standard.string(forKey: "internet")
        guard network == "WIFI" || network == "ANY" else { return "Internet access is off." }
        guard let origin = URLComponents(string: Self.server.trimmingCharacters(in: .whitespacesAndNewlines)),
              origin.scheme == "https", !(origin.host ?? "").isEmpty,
              origin.user == nil, origin.password == nil, origin.query == nil, origin.fragment == nil,
              origin.path.isEmpty || origin.path == "/", let base = origin.url else {
            return "Online reports are unavailable."
        }
        if network == "WIFI", !(await wifiAvailable()) {
            return "Connect to Wi-Fi to continue."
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
                    return "This report is no longer available."
                }
                request.httpMethod = "POST"
                request.httpBody = report.wire
                request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            }
            guard UserDefaults.standard.string(forKey: "internet") == network else { return "Network settings changed. Try again." }
            let (bytes, response) = try await session.bytes(for: request)
            guard let http = response as? HTTPURLResponse,
                  http.value(forHTTPHeaderField: "TrailMesh-Feed") == "1" else {
                throw URLError(.badServerResponse)
            }
            let code = http.statusCode
            if publishID != nil {
                return code == 200 || code == 201 ? "Published." : "Server declined the report."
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
            return "New reports saved: \(saved). Rejected: \(rejected)."
        } catch {
            return publishID == nil ? "Download interrupted. Check the server and try again." :
                "Publication unconfirmed. Retry to check."
        }
    }
}
