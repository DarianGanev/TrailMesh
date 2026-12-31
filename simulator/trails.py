"""Extract synthetic walking itineraries from the pinned OSM trail network."""

import argparse
from hashlib import sha256
import json
from math import cos, dist, radians
from pathlib import Path

SOURCE = "6d324e6532cd879fba356178d4884105f86df238359fa7ed2adfeb6cbfde4317"
ORIGIN = (23.3742538, 42.1887569)  # Malyovitsa Hut, OSM way 91744897.
METERS = (111195 * cos(radians(ORIGIN[1])), 111195)


def project(lon, lat):
    return ((lon - ORIGIN[0]) * METERS[0], (lat - ORIGIN[1]) * METERS[1])


def extract(source):
    import networkx as nx
    import osmium

    if sha256(source.read_bytes()).hexdigest() != SOURCE:
        raise ValueError("Expected the pinned Rila regional OSM extract")
    graph = nx.Graph()
    points, peaks = {}, {}

    class Trails(osmium.SimpleHandler):
        def node(self, node):
            if node.tags.get("natural") == "peak" and node.tags.get("name"):
                peaks[node.id] = project(node.location.lon, node.location.lat)

        def way(self, way):
            if way.tags.get("highway") not in {"path", "footway", "track", "steps"}:
                return
            if way.tags.get("foot", way.tags.get("access")) in {"no", "private"}:
                return
            previous = None
            for node in way.nodes:
                xy = project(node.lon, node.lat)
                if dist(xy, (0, 0)) > 16000:
                    previous = None
                    continue
                points[node.ref] = xy
                if previous is not None:
                    graph.add_edge(previous, node.ref, weight=dist(points[previous], xy))
                previous = node.ref

    Trails().apply_file(str(source), locations=True)
    hut = min(graph, key=lambda n: dist(points[n], (0, 0)))
    if dist(points[hut], (0, 0)) > 100:
        raise ValueError("No trail near the hut")
    lengths, paths = nx.single_source_dijkstra(graph, hut, cutoff=15000)
    print("Network:", hut, len(paths), round(max(lengths.values())), len(peaks))
    snapped = {}
    for peak, xy in sorted(peaks.items()):
        if dist(xy, (0, 0)) > 15100:
            continue
        nearest = min(paths, key=lambda n: dist(points[n], xy))
        if dist(points[nearest], xy) <= 100 and lengths[nearest] >= 3000:
            snapped[nearest] = peak
    ends = sorted(snapped)
    # Spread the destinations across the network without consulting delivery outcomes.
    selected = []
    while ends and len(selected) < 10:
        farthest = max(ends, key=lambda n: min(dist(points[n], points[k]) for k in [hut, *selected]))
        selected.append(farthest)
        ends.remove(farthest)
    if len(selected) < 2:
        raise ValueError("Too few distinct trail destinations")
    return dict(source_sha256=SOURCE, attribution="© OpenStreetMap contributors, ODbL 1.0, Geofabrik 2026-11-16",
                origin=ORIGIN, hut_node=hut, peak_nodes=[snapped[n] for n in selected],
                routes=[[points[n] for n in paths[end]] for end in selected])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("--out", type=Path, default=Path("simulator/results/trails.json"))
    args = parser.parse_args()
    data = extract(args.source)
    args.out.parent.mkdir(exist_ok=True, parents=True)
    args.out.write_text(json.dumps(data), encoding="utf-8")
    print("Selected peak nodes:", data["peak_nodes"])
