"""Generate optional offline place details using the IDs in a region's own index."""
import argparse
import json
import math
import re
from collections import defaultdict
from pathlib import Path
from urllib.parse import quote, unquote

HERE = Path(__file__).parent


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


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("places", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--refresh", action="store_true")
    args = parser.parse_args()
    places = json.loads(args.places.read_text(encoding="utf-8"))["places"]
    tags = read_tags(args.source, {p["id"] for p in places})
    cache = HERE / "wikidata.json"
    if args.refresh:
        from refresh_wikidata import refresh
        refresh(sorted({t["wikidata"] for t in tags.values() if re.fullmatch(r"Q[1-9]\d*", t.get("wikidata", ""))}), cache)
    snapshot = json.loads(cache.read_text(encoding="utf-8"))
    article_file = HERE / "articles.json"
    if args.refresh:
        from refresh_articles import refresh
        updated = refresh(places, tags, snapshot)
        article_file.write_text(json.dumps(updated, ensure_ascii=False, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    articles = json.loads(article_file.read_text(encoding="utf-8"))
    rows = build(places, tags, snapshot, articles)
    payload = json.dumps(rows, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode()
    if len(payload) > 8 * 1024 * 1024:
        raise ValueError("Place details exceed 8 MiB")
    args.output.write_bytes(payload)
    print(f"Generated details for {len(rows)} places")
