import CoreLocation
import MapLibre
import UIKit
import SwiftUI
import TrailMeshMaps
import TrailMeshReports

extension ExploreView {
    var bookmarks: Set<String> { Set(savedPlaces.split(separator: "|").map(String.init)) }

    private var titles: [String: String] {
        (try? JSONDecoder().decode([String: String].self, from: routeTitles)) ?? [:]
    }

    func planTitle(_ plan: SavedPlan, end: Place?, stops: [Place]) -> String {
        if let name = titles[plan.id] { return name }
        if plan.origin == plan.destination, let first = stops.first {
            return first.displayName + (stops.count == 1 ? " out and back" : " return")
        }
        return end?.displayName ?? "Saved route"
    }

    func nameSheet(_ plan: SavedPlan) -> some View {
        let saved = SavedPlan.read(savedRoute).contains(plan)
        return AtlasSheet(title: "Name this hike", back: { namingPlan = nil }) {
            TextField("Route name", text: $routeName)
                .padding(14).background(AtlasStyle.subtle, in: RoundedRectangle(cornerRadius: 14))
            if saved {
                Button("Remove saved route", role: .destructive) {
                    var names = titles
                    names.removeValue(forKey: plan.id)
                    routeTitles = (try? JSONEncoder().encode(names)) ?? routeTitles
                    savedRoute = plan.toggled(in: savedRoute)
                    namingPlan = nil
                }
            }
        } footer: {
            AtlasFooter {
                Button("Save route") {
                    let name = routeName.trimmingCharacters(in: .whitespacesAndNewlines)
                    var names = titles
                    names[plan.id] = name.isEmpty ? nil : String(name.prefix(42))
                    routeTitles = (try? JSONEncoder().encode(names)) ?? routeTitles
                    let others = SavedPlan.read(savedRoute).filter { $0 != plan }
                    savedRoute = ([plan] + others).map(\.id).joined(separator: "\n")
                    showLibraryAfterNaming = true
                    namingPlan = nil
                }.buttonStyle(AtlasActionStyle())
            }
        }
    }

    private func savedPlanRow(_ plan: SavedPlan, resources: ExploreMapResources) -> some View {
        func resolve(_ id: String) -> Place? {
            if let place = resources.places.places.first(where: { $0.id == id }) { return place }
            let parts = id.split(separator: ":")
            guard parts.count == 3, parts[0] == "map", let lat = Int64(parts[1]), let lon = Int64(parts[2]) else { return nil }
            let point = MapPoint(latE7: lat, lonE7: lon)
            guard resources.contains(point) else { return nil }
            return Place(mapSymbol: "Map point", at: point)
        }
        let start = plan.origin.flatMap { resolve($0) }
        let stops = plan.stops.compactMap { resolve($0) }
        let end = resolve(plan.destination)
        let missing = end == nil || (plan.origin != nil && start == nil) || stops.count != plan.stops.count
        let count = stops.isEmpty ? "" : " · \(stops.count) " + (stops.count == 1 ? "stop" : "stops")
        let summary = missing ? "Download the missing map to reopen" :
            "From \(start?.displayName ?? "Current location") · Grade \(plan.grade)\(count)"
        return Button {
            plannerStart = start
            plannerStops = stops
            plannerDestination = end
            editingRoute = false
            savedGrade = plan.grade
            showingSaved = false
        } label: {
            HStack {
                AtlasRow(title: planTitle(plan, end: end, stops: stops),
                         subtitle: route.navigating ? "End your hike to reopen" : summary,
                         icon: "point.topleft.down.to.point.bottomright.curvepath")
                if !missing && !route.navigating {
                    Image(systemName: "chevron.right").font(.caption).foregroundStyle(AtlasStyle.accent)
                }
            }
        }
        .buttonStyle(.plain)
        .disabled(route.navigating || missing)
    }

    var sketchTools: some View {
        HStack {
            mapTool("Cancel", icon: "xmark") { sketch = nil }.exploreGlass(in: Circle())
            Spacer()
            Text("Tap to draw a path").font(.subheadline.weight(.medium))
                .padding(.horizontal, 14).frame(minHeight: 40).exploreGlass(in: Capsule())
            Spacer()
            mapTool("Undo", icon: "arrow.uturn.backward") { _ = sketch?.popLast() }
                .exploreGlass(in: Circle())
        }
        .padding(.horizontal, 12)
    }

    func sketchPanel(_ points: [MapPoint], inset: CGFloat) -> some View {
        let meters = zip(points, points.dropFirst()).reduce(0.0) { total, pair in
            let a = pair.0.coordinate
            let b = pair.1.coordinate
            return total + CLLocation(latitude: a.latitude, longitude: a.longitude)
                .distance(from: CLLocation(latitude: b.latitude, longitude: b.longitude))
        }
        return VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("Draw a path").font(.title2.bold())
                Spacer()
                Text("\(Int(meters.rounded())) m").bold()
            }
            Text("\(points.count) points · Unverified straight segments")
                .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            HStack(spacing: 10) {
                Button { sketch = [] } label: { Text("Clear").frame(maxWidth: .infinity) }
                    .buttonStyle(CairnSecondaryAction())
                Button {
                    if let data = try? JSONEncoder().encode(points) {
                        savedSketch = data
                        sketch = nil
                    }
                } label: {
                    Label("Save path", systemImage: "bookmark")
                }.buttonStyle(AtlasActionStyle()).disabled(points.count < 2)
            }.frame(minHeight: 48)
        }
        .padding(18)
        .background(Color(uiColor: .systemBackground), in: RoundedRectangle(cornerRadius: 26))
        .padding(.horizontal, 10).padding(.bottom, inset)
    }

    func savedSheet(_ resources: ExploreMapResources) -> some View {
        let ids = bookmarks
        let saved = resources.places.places.filter { ids.contains($0.id) }
        let plans = SavedPlan.read(savedRoute)
        return AtlasSheet(title: "Saved") {
            if route.result == nil {
                if let path = try? JSONDecoder().decode([MapPoint].self, from: savedSketch), path.count >= 2 {
                    Button {
                        showingSaved = false
                        sketch = path
                        cameraRequest = ExploreCameraRequest(command: .fullscreen(path))
                    } label: {
                        Label("My drawn path", systemImage: "pencil").frame(minHeight: 44)
                    }
                }
                Button {
                    showingSaved = false
                    sketch = []
                } label: {
                    Label("Draw a path", systemImage: "pencil").frame(minHeight: 44)
                }
            }
            if !plans.isEmpty { Text("Routes").font(.headline) }
            ForEach(plans) { plan in
                savedPlanRow(plan, resources: resources)
            }
            if saved.isEmpty && plans.isEmpty {
                Text("Use the bookmark on a place or route to find it here.").foregroundStyle(AtlasStyle.muted)
            }
            if !saved.isEmpty { Text("Places").font(.headline) }
            ForEach(saved, id: \.id) { place in
                Button {
                    savedSelection = place
                    showingSaved = false
                } label: {
                    HStack {
                        let hut = place.id == ExplorePlaceDetails.hutID
                        if hut || place.id == ExplorePlaceDetails.summitID {
                            Image(hut ? "HutMalyovitsaAutumn" : "MalyovitsaPeak")
                                .resizable().scaledToFill()
                                .frame(width: 48, height: 48)
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                                .accessibilityHidden(true)
                            AtlasRow(title: place.displayName, subtitle: hut ? "1,976 m" : "2,729 m")
                        } else {
                            AtlasRow(title: place.displayName, icon: place.kind == "hut" ? "house" : "mountain.2")
                        }
                        Image(systemName: "chevron.right").font(.caption)
                    }
                }
                .buttonStyle(.plain)
                .accessibilityLabel(place.displayName)
            }
        } footer: {
            AtlasFooter {
                Button {
                    searchAfterSaved = true
                    showingSaved = false
                } label: {
                    Text("Find a place").frame(maxWidth: .infinity)
                }.buttonStyle(CairnSecondaryAction())
                    .accessibilityIdentifier("saved.search")
            }
        }
        .atlasPresentation(0.49)
    }
}
