import CoreLocation
import Foundation
import Observation
import Network
import SwiftUI
import TrailMeshMaps
import TrailMeshReports

@MainActor
@Observable
final class ExploreReportDraft {
    struct Position {
        let point: MapPoint
        let accuracy: Int64
        let isGPS: Bool
    }

    var category: ReportCategory = .trail {
        didSet { if category != oldValue { status = category.statuses[0] } }
    }
    var status = ReportCategory.trail.statuses[0]
    var note = ""
    var position: Position?
    var publicConsent = false

    var canSave: Bool {
        position != nil && publicConsent && note.unicodeScalars.count <= 500 && note.utf8.count <= 2048
    }

    func submission() -> (draft: ReportDraft, point: MapPoint)? {
        guard canSave, let position else { return nil }
        let timestamp = ExploreReports.now()
        return (ReportDraft(category: category.rawValue, status: status,
            observedAt: timestamp, latitude: position.point.latE7, longitude: position.point.lonE7,
            accuracy: position.accuracy, note: note, expiresAt: timestamp + 24 * 60 * 60 * 1_000, maxHops: 4),
            position.point)
    }
}

enum ReportCategory: String, CaseIterable, Identifiable {
    case water, obstruction, trail, weather, campsite, hut, crowding, note
    var id: Self { self }
    var title: String {
        switch self {
        case .water: "Water"
        case .obstruction: "Obstruction"
        case .trail: "Trail condition"
        case .weather: "Weather"
        case .campsite: "Campsite"
        case .hut: "Hut"
        case .crowding: "Crowding"
        case .note: "Trail note"
        }
    }
    var statuses: [String] {
        switch self {
        case .water: ["flowing", "low", "dry", "unknown"]
        case .obstruction: ["clear", "partial", "blocked", "unknown"]
        case .trail: ["good", "muddy", "icy", "damaged", "blocked", "unknown"]
        case .weather: ["clear", "rain", "snow", "storm", "fog", "unknown"]
        case .campsite: ["available", "occupied", "closed", "unknown"]
        case .hut: ["open", "closed", "unknown"]
        case .crowding: ["quiet", "moderate", "busy", "unknown"]
        case .note: ["observed", "unknown"]
        }
    }

    var icon: String {
        switch self {
        case .water: "drop"
        case .obstruction: "exclamationmark.octagon"
        case .trail: "point.topleft.down.to.point.bottomright.curvepath"
        case .weather: "cloud"
        case .campsite: "tent"
        case .hut: "house"
        case .crowding: "person.2"
        case .note: "text.bubble"
        }
    }

    static func icon(for report: StoredReport) -> String {
        ReportCategory(rawValue: report.category)?.icon ?? "text.bubble"
    }

    static func title(for report: StoredReport) -> String {
        ReportCategory(rawValue: report.category)?.title ?? "Trail report"
    }
}

private extension View {
    func reportPickerStyle() -> some View {
        pickerStyle(.menu)
            .frame(maxWidth: .infinity, minHeight: 50, alignment: .leading)
            .padding(.horizontal, 12)
            .background(AtlasStyle.subtle, in: RoundedRectangle(cornerRadius: 14))
            .tint(AtlasStyle.ink)
    }
}

struct ExploreReportComposer: View {
    @Bindable var form: ExploreReportDraft
    let reports: ExploreReports
    let location: ExploreLocation
    let coverage: DownloadedCoverage
    let pickPin: () -> Void
    let saved: (MapPoint) -> Void
    let refreshMarkers: () -> Void

    @State private var waitingForLocation = false
    @State private var saving = false
    @State private var publish = false
    @State private var publication = ""
    @State private var savedPoint: MapPoint?
    @AppStorage("internet") private var internet = "OFF"
    @State private var storageNeedsAttention = false
    @State private var error: String?

    var body: some View {
        AtlasSheet(title: "Leave a report", canClose: !saving) {
            Text("Report type").font(.subheadline.weight(.semibold))
            Picker("Report type", selection: $form.category) {
                ForEach(ReportCategory.allCases) { category in
                    Text(category.title).tag(category)
                }
            }
            .reportPickerStyle()
            Text("Condition").font(.subheadline.weight(.semibold))
            Picker("Condition", selection: $form.status) {
                ForEach(form.category.statuses, id: \.self) { Text($0.capitalized) }
            }
            .reportPickerStyle()
            Text("Report location").font(.subheadline.weight(.semibold)).accessibilityAddTraits(.isHeader)
            VStack(spacing: 0) {
                Button(action: pickPin) {
                    AtlasRow(title: "Choose a point on the map", subtitle: positionDetail(isGPS: false), icon: "mappin")
                }
                .buttonStyle(.plain)
                AtlasDivider()
                Button(action: requestLocation) {
                    AtlasRow(title: "Use current location", subtitle: positionDetail(isGPS: true), icon: "location")
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 12)
            .background(AtlasStyle.subtle, in: RoundedRectangle(cornerRadius: 14))
            if waitingForLocation { ProgressView("Getting your location…") }
            if let error { Text(error).foregroundStyle(AtlasStyle.muted) }
            VStack(alignment: .leading, spacing: 4) {
                Text("Note").font(.subheadline.weight(.semibold))
                TextField("Describe what you saw", text: $form.note, axis: .vertical)
                    .lineLimit(2...5)
                    .padding(10)
                    .background(AtlasStyle.subtle, in: RoundedRectangle(cornerRadius: 12))
            }
            if form.note.unicodeScalars.count > 500 || form.note.utf8.count > 2048 {
                Text("Shorten the note to 500 characters or fewer. Some characters use more space.")
                    .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            }
            Toggle("I understand this is a public report", isOn: $form.publicConsent)
            Text("Other hikers may receive this report and its location. It expires after 24 hours.")
                .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            Toggle("Publish online", isOn: $publish)
                .disabled(OnlineReports.server.isEmpty || internet == "OFF")
            Text(OnlineReports.server.isEmpty ? "Online publishing is unavailable. Nearby works offline." :
                 internet == "OFF" ? "Enable internet access to publish." :
                 "Anyone can see the note, time, location and signing key.")
                .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            if storageNeedsAttention {
                ExploreReportStorageActions(reports: reports) {
                    if reports.needsClockRecovery { await reports.page(in: coverage) }
                    if !reports.needsClockRecovery { error = nil }
                    refreshMarkers()
                }
            }
        } footer: {
            AtlasFooter {
                Button(saving ? "Saving…" : (publish ? "Publish report" : "Save report"), action: save)
                    .buttonStyle(AtlasActionStyle())
                    .disabled(saving || waitingForLocation || !form.canSave)
            }
        }
        .disabled(saving)
        .interactiveDismissDisabled(saving)
        .alert("Report saved on this phone", isPresented: Binding(
            get: { savedPoint != nil }, set: { _ in }
        )) {
            Button("Done") {
                if let savedPoint { saved(savedPoint) }
                savedPoint = nil
            }
        } message: { Text(publication) }
        .onDisappear { location.cancelFix(for: .composer) }
        .onChange(of: location.fix) { _, _ in
            if waitingForLocation, !saving, location.recentFix != nil { applyLocation() }
        }
        .onChange(of: location.issue) { _, issue in
            if waitingForLocation, let issue {
                waitingForLocation = false
                error = issue == .denied ? "Location access is off. Choose a point on the map." : "Couldn’t get a precise location. Try again or choose on the map."
            }
        }
    }

    private func positionDetail(isGPS: Bool) -> String? {
        guard let position = form.position, position.isGPS == isGPS else { return nil }
        return "Selected, about \(position.accuracy) m accuracy"
    }

    private func requestLocation() {
        error = nil
        if location.recentFix != nil { applyLocation() }
        else {
            waitingForLocation = true
            location.requestFix(for: .composer)
            if let issue = location.issue {
                waitingForLocation = false
                error = issue == .denied ? "Location access is off. Choose a point on the map." : "Couldn’t get your location."
            }
        }
    }

    private func applyLocation() {
        waitingForLocation = false
        guard let fix = location.recentFix, let point = MapPoint(coordinate: fix.coordinate) else {
            error = "Couldn’t get a precise location. Choose a point on the map."
            return
        }
        guard coverage.contains(point) else {
            error = "Your location is outside the downloaded map."
            return
        }
        form.position = .init(point: point, accuracy: Int64(ceil(fix.horizontalAccuracy)), isGPS: true)
    }

    private func save() {
        guard !saving, !waitingForLocation, let submission = form.submission() else { return }
        saving = true
        error = nil
        Task {
            defer { saving = false }
            do {
                let id = try await reports.save(submission.draft)
                if publish {
                    publication = await OnlineReports.exchange(publishID: id)
                    savedPoint = submission.point
                } else {
                    saved(submission.point)
                }
            } catch ExploreReports.SaveFailure.storageLimit {
                storageNeedsAttention = true
                error = "Report storage is full. This report hasn’t been saved."
            } catch ReportStoreError.clock {
                storageNeedsAttention = true
                error = "Check your device date and time, then recover the report clock below."
            } catch {
                self.error = "The report couldn’t be saved. Check your device clock and try again."
            }
        }
    }
}
