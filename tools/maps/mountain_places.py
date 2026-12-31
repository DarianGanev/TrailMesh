"""Index named map features and choose a known hut-to-summit routing check."""
import json
from pathlib import Path
import sys

import osmium
from pack import encode, validate_places

ENDPOINTS = {
    "rila": ("way/91744897", "node/274078291"),
    "pirin": ("way/437122447", "node/274078063"),
    "vitosha": ("way/55188093", "node/26862677"),
}


def kind(tags):
    if tags.get("tourism") in ("alpine_hut", "wilderness_hut"):
        return "hut"
    if tags.get("natural") == "peak":
        return "peak"
    if tags.get("amenity") == "shelter":
        return "shelter"
    if tags.get("amenity") == "drinking_water" or tags.get("natural") == "spring":
        return "water"
    if tags.get("highway") == "trailhead":
        return "trailhead"
    if tags.get("place"):
        return "place"


class Places(osmium.SimpleHandler):
    def __init__(self, bounds):
        super().__init__()
        self.bounds = bounds
        self.places = []

    def node(self, node):
        if node.location.valid():
            self.add(node, "node", node.location.lat, node.location.lon)

    def way(self, way):
        if not kind(way.tags):
            return
        coords = [n for n in way.nodes if n.location.valid()]
        if coords:
            lat = sum(n.lat for n in coords) / len(coords)
            lon = sum(n.lon for n in coords) / len(coords)
            self.add(way, "way", lat, lon)

    def add(self, obj, source, lat, lon):
        tags = dict(obj.tags)
        category = kind(tags)
        name = tags.get("name") or tags.get("name:bg") or tags.get("name:en")
        if not category or not name or len(name) > 120:
            return

        west, south, east, north = self.bounds
        lat, lon = round(lat * 1e7), round(lon * 1e7)
        if not (west <= lon <= east and south <= lat <= north):
            return

        aliases = []
        for key in ("name:bg", "name:en", "int_name", "alt_name", "short_name"):
            for alias in tags.get(key, "").split(";"):
                if alias and alias != name and len(alias) <= 120 and alias not in aliases:
                    aliases.append(alias)
        self.places.append(dict(id=f"{source}/{obj.id}", name=name, aliases=aliases[:8],
                                kind=category, latE7=lat, lonE7=lon))


def build(metadata, output):
    bounds = metadata["boundsE7"]
    handler = Places(bounds)
    handler.apply_file(str(output / "work/rila.osm.pbf"), locations=True, idx="flex_mem")
    places = sorted(handler.places, key=lambda p: (p["name"], p["id"]))
    doc = dict(format=1, places=places)
    validate_places(doc, bounds)
    index = {p["id"]: p for p in places}
    hut, peak = (index[key] for key in ENDPOINTS[metadata["id"]])
    if hut["kind"] != "hut" or peak["kind"] != "peak":
        raise ValueError("Check the region's routing endpoints against the new extract")
    smoke = dict(format=1, maximumHikingDifficulty=3, start=hut, end=peak,
                 description="Offline routing check", query=peak["name"])
    if metadata["id"] == "rila":
        smoke["description"] = ("Public OSM Malyovitsa hut to peak, explicit mapped difficulty 3; "
                                "graph verification only, not a safety recommendation")
    for key, place in (("from", hut), ("to", peak)):
        smoke[key] = {axis: place[axis] for axis in ("latE7", "lonE7")}
    (output / "pack/places.json").write_bytes(encode(doc))
    (output / "route-smoke.json").write_bytes(encode(smoke))


if __name__ == "__main__":
    build(json.loads(Path(sys.argv[1]).read_bytes()), Path(sys.argv[2]))
