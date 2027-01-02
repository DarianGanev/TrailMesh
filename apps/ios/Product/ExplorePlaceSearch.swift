import SwiftUI
import TrailMeshMaps

struct ExplorePlaceSearch: View {
    let index: PlaceIndex
    var useCurrentLocation: (() -> Void)? = nil
    let select: (Place) -> Void

    @State private var query = ""
    @State private var results: [Place] = []
    @State private var resultsQuery: String?
    @FocusState private var searchFocused: Bool
    private var searchTerm: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        AtlasSheet("Find a place") {
            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass").accessibilityHidden(true)
                TextField("Search huts and summits", text: $query)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.search)
                    .focused($searchFocused)
                if !query.isEmpty {
                    Button { query = "" } label: {
                        Label("Clear search", systemImage: "xmark")
                            .labelStyle(.iconOnly)
                            .font(.subheadline)
                            .frame(width: 44, height: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 12)
            .frame(minHeight: 46)
            .background(AtlasStyle.subtle, in: RoundedRectangle(cornerRadius: 14))
            .overlay {
                RoundedRectangle(cornerRadius: 14)
                    .strokeBorder(searchFocused ? AtlasStyle.accent : AtlasStyle.rule, lineWidth: searchFocused ? 2 : 1)
                    .allowsHitTesting(false)
            }
            if let useCurrentLocation, searchTerm.isEmpty {
                Button(action: useCurrentLocation) {
                    AtlasRow(title: "Use current location", icon: "location")
                }
                .buttonStyle(.plain)
            }
            if !searchTerm.isEmpty, resultsQuery != searchTerm {
                ProgressView("Searching…")
            } else if results.isEmpty {
                Text(searchTerm.isEmpty ? "Try a hut, summit, or trailhead." : "No matching places. Try another name.")
                    .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            } else {
                LazyVStack(spacing: 0) {
                    ForEach(results, id: \.id) { place in
                        Button {
                            if resultsQuery == searchTerm { select(place) }
                        } label: {
                            HStack {
                                AtlasRow(title: place.displayName, subtitle: place.displayName == place.name ? Self.kindName(place.kind) : place.name,
                                         icon: Self.kindIcon(place.kind))
                                Image(systemName: "chevron.right")
                                    .font(.caption).foregroundStyle(AtlasStyle.muted)
                                    .accessibilityHidden(true)
                            }
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(place.name)
                        AtlasDivider()
                    }
                }
            }
        }
        .task(id: searchTerm) {
            let term = searchTerm
            guard !term.isEmpty else {
                let featured = ["way/91744897", "node/274078291"]
                let first = featured.compactMap { id in index.places.first { $0.id == id } }
                results = first + Array(index.places.lazy.filter {
                    !featured.contains($0.id) && ["hut", "peak"].contains($0.kind)
                }.prefix(10))
                resultsQuery = term
                return
            }
            do {
                try await Task.sleep(for: .milliseconds(120))
                let online = UserDefaults.standard.string(forKey: "internet") ?? "OFF"
                let matches = await Task.detached { [index] in
                    let local = index.search(term)
                    guard online != "OFF", term.count >= 2,
                          let url = Bundle.main.url(forResource: "bulgaria", withExtension: "tsv", subdirectory: "guides"),
                          let text = try? String(contentsOf: url, encoding: .utf8) else { return local }
                    let query = term.lowercased()
                    var places = local
                    for line in text.split(separator: "\n") {
                        let fields = line.split(separator: "\t", omittingEmptySubsequences: false)
                        guard fields.count == 5, fields.prefix(3).contains(where: { $0.lowercased().hasPrefix(query) }),
                              let lat = Int64(fields[3]), let lon = Int64(fields[4]),
                              !local.contains(where: { $0.name == String(fields[0]) }) else { continue }
                        places.append(Place(mapSymbol: String(fields[0]), at: MapPoint(latE7: lat, lonE7: lon)))
                        if places.count >= local.count + 12 { break }
                    }
                    return places
                }.value
                try Task.checkCancellation()
                results = matches
                resultsQuery = term
            } catch {}
        }
    }

    private static func kindIcon(_ kind: String) -> String {
        switch kind {
        case "hut", "shelter": "house"
        case "peak": "mountain.2"
        default: "mappin"
        }
    }

    static func kindName(_ kind: String) -> String {
        switch kind {
        case "hut": "Hut"
        case "peak": "Summit"
        case "shelter": "Shelter"
        case "water": "Water"
        case "trailhead": "Trailhead"
        default: "Place"
        }
    }
}
