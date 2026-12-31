"""Generate optional offline place details using the IDs in a region's own index."""
import argparse
import json
import math
import re
from collections import defaultdict
from pathlib import Path
from urllib.parse import quote, unquote

HERE = Path(__file__).parent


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


def build_index(metadata, output):
    import osmium
    from pack import encode, validate_places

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


def read_tags(source, ids):
    import osmium

    tags = {}

    class Reader(osmium.SimpleHandler):
        def collect(self, obj):
            prefix = "node" if obj.is_node() else "way" if obj.is_way() else "relation"
            key = f"{prefix}/{obj.id}"
            if key in ids:
                tags[key] = dict(obj.tags)

        node = way = relation = collect

    Reader().apply_file(str(source))
    return tags


def point(place):
    return place["latE7"] / 1e7, place["lonE7"] / 1e7


def metres(a, b):
    lat, lon = map(math.radians, a)
    other, east = map(math.radians, b)
    h = math.sin((lat - other) / 2)**2 + math.cos(lat) * math.cos(other) * math.sin((lon - east) / 2)**2
    return round(12_742_000 * math.asin(min(1, math.sqrt(h))))


def text(value, limit=180):
    return " ".join(value.split())[:limit] if isinstance(value, str) else ""


def facts(place, tags, snapshot, article):
    data = {"kind": place["kind"]}
    raw = tags.get("ele", "")
    if re.fullmatch(r"-?\d{1,4}(?:\.\d+)?", raw) and -500 <= float(raw) <= 9000:
        data["elevation"] = round(float(raw))
    attrs = {}
    for key, label in [("operator", "Operator"), ("capacity", "Capacity"), ("shelter_type", "Shelter type"),
                       ("opening_hours", "Mapped hours"), ("access", "Access"), ("fee", "Fee"),
                       ("intermittent", "Intermittent"), ("wheelchair", "Wheelchair access"),
                       ("phone", "Listed phone"), ("contact:phone", "Listed phone")]:
        if value := text(tags.get(key), 90):
            attrs.setdefault(label, value.replace("_", " "))
    if attrs:
        data["attributes"] = attrs
    item = tags.get("wikidata", "")
    entity = snapshot.get(item, {})
    if entity and metres(point(place), (entity["lat"], entity["lon"])) > 500:
        entity = {}
    if article and (not item or item == article["qid"]) and metres(point(place), (article["lat"], article["lon"])) <= (500 if item else 200):
        entity = article
        item = article["qid"]
        data["summary"] = article["intro"]
        data["excerpt"] = True
    if entity and re.fullmatch(r"Q[1-9]\d*", item):
        data["wikidata"] = item
    wiki = "bg:" + article["title"] if data.get("excerpt") else entity.get("wiki") or tags.get("wikipedia", "")
    lang, _, title = wiki.partition(":")
    if lang in ("bg", "en") and title and len(title) <= 160 and ":" not in title:
        data["article"] = f"https://{lang}.wikipedia.org/wiki/" + quote(title.replace(" ", "_"), safe="")
    image = entity.get("image", "")
    if image and len(image) <= 200 and "/" not in image:
        data["image"] = "https://commons.wikimedia.org/wiki/File:" + quote(image.replace(" ", "_"), safe="")
    return data


def build(places, tags, snapshot, articles):
    # Index landmarks once. Distances are straight lines, never walking estimates.
    grid = defaultdict(list)
    def cell(p):
        lat, lon = point(p)
        return math.floor(lat * 10), math.floor(lon * 5)

    shared = defaultdict(list)
    for p in places:
        shared[tags.get(p["id"], {}).get("wikidata")].append(p)
        if p["kind"] in ("hut", "shelter", "peak", "trailhead"):
            grid[cell(p)].append(p)
    result = {}
    for p in places:
        row = facts(p, tags.get(p["id"], {}), snapshot, articles.get(p["id"]))
        x, y = cell(p)
        nearby = []
        for i in range(x - 1, x + 2):
            for j in range(y - 1, y + 2):
                for other in grid[i, j]:
                    if other["id"] == p["id"] or other["name"] == p["name"]:
                        continue
                    distance = metres(point(p), point(other))
                    if 25 <= distance <= 10000:
                        nearby.append((distance, other["name"], other["kind"]))
        picks = []
        for distance, name, kind in sorted(nearby):
            if any(hit["name"] == name for hit in picks):
                continue
            picks.append({"name": name, "metres": distance, "kind": kind})
            if len(picks) == 3:
                break
        if picks:
            row["nearby"] = picks
        elif p["kind"] == "place":
            towns = sorted((metres(point(p), point(t)), t["name"]) for t in places
                           if t["kind"] == "place" and t["name"] != p["name"]
                           and tags.get(t["id"], {}).get("place") in ("city", "town", "village"))
            row["nearby"] = [dict(name=name, metres=d, kind="place") for d, name in towns[:3] if 25 <= d <= 10000]
        item = tags.get(p["id"], {}).get("wikidata")
        if item and len(shared[item]) > 1:
            title = row.get("article", "")
            base = unquote(title.rsplit("/", 1)[-1]).replace("_", " ").split(" (")[0]
            matches = [peer for peer in shared[item] if peer["name"].casefold() == base.casefold()]
            if len(matches) != 1 or matches[0]["id"] != p["id"]:
                for key in ("wikidata", "article", "summary", "image", "excerpt"):
                    row.pop(key, None)
        result[p["id"]] = row
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("places", type=Path)
    parser.add_argument("output", type=Path, nargs="?")
    parser.add_argument("--index", action="store_true", help="Build a place index from region metadata and a build directory")
    parser.add_argument("--refresh", action="store_true")
    args = parser.parse_args()
    if args.index:
        if args.output or args.refresh:
            parser.error("--index expects only metadata and the build directory")
        build_index(json.loads(args.source.read_bytes()), args.places)
        return
    if not args.output:
        parser.error("Provide an output path for the place details")
    places = json.loads(args.places.read_text(encoding="utf-8"))["places"]
    tags = read_tags(args.source, {p["id"] for p in places})
    cache = HERE / "wikidata.json"
    if args.refresh:
        from guides import refresh_articles, refresh_wikidata
        refresh_wikidata(sorted({t["wikidata"] for t in tags.values() if re.fullmatch(r"Q[1-9]\d*", t.get("wikidata", ""))}), cache)
    snapshot = json.loads(cache.read_text(encoding="utf-8"))
    article_file = HERE / "articles.json"
    if args.refresh:
        updated = refresh_articles(places, tags, snapshot)
        article_file.write_text(json.dumps(updated, ensure_ascii=False, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    articles = json.loads(article_file.read_text(encoding="utf-8"))
    rows = build(places, tags, snapshot, articles)
    payload = json.dumps(rows, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode()
    if len(payload) > 8 * 1024 * 1024:
        raise ValueError("Place details exceed 8 MiB")
    args.output.write_bytes(payload)
    print(f"Generated details for {len(rows)} places")


if __name__ == "__main__":
    main()
