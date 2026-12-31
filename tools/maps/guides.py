"""Refresh offline guide snapshots and credited Wikimedia photos."""
import argparse
import hashlib
import html
import json
import re
import tempfile
import time
from pathlib import Path
from urllib.parse import unquote, urlencode, urlsplit
from urllib.request import Request, urlopen


def fetch(ids):
    params = dict(action="wbgetentities", ids="|".join(ids), format="json",
                  props="claims|sitelinks|descriptions", languages="en|bg",
                  sitefilter="bgwiki|enwiki", maxlag=5)
    request = Request("https://www.wikidata.org/w/api.php?" + urlencode(params),
                      headers={"User-Agent": "TrailMesh/0.1 (https://github.com/DarianGanev/TrailMesh; offline guides)"})
    with urlopen(request, timeout=30) as response:
        return json.load(response)["entities"]


def compact(entity):
    def claim(key):
        for item in entity.get("claims", {}).get(key, []):
            if item.get("rank") != "deprecated":
                value = item["mainsnak"].get("datavalue", {}).get("value")
                if value is not None:
                    return value
    coord = claim("P625")
    if not coord or not coord.get("globe", "").endswith("/Q2"):
        return None
    result = {"lat": coord["latitude"], "lon": coord["longitude"]}
    for language in ("bg", "en"):
        title = entity.get("sitelinks", {}).get(language + "wiki", {}).get("title")
        if title:
            result["wiki"] = language + ":" + title
            break
    description = entity.get("descriptions", {}).get("en", {}).get("value")
    if description:
        result["description"] = description
    image = claim("P18")
    if image:
        result["image"] = image
    return result


def refresh_wikidata(ids, destination):
    results = {}
    for start in range(0, len(ids), 15):
        group = ids[start:start + 15]
        for key, entity in fetch(group).items():
            if key in group and (entry := compact(entity)):
                results[key] = entry
        time.sleep(1)
    destination.write_text(json.dumps(results, ensure_ascii=False, sort_keys=True, indent=2) + "\n", encoding="utf-8")


def titles(place, tags):
    lang, _, title = tags.get("wikipedia", "").partition(":")
    if lang == "bg":
        yield title.replace("_", " ")
    name = place["name"]
    if place["kind"] == "hut":
        name = re.sub(r"^(хижа|х\.)\s*", "", name, flags=re.I)
        yield name + " (хижа)"
    elif place["kind"] == "peak":
        yield name + " (връх)"
        yield name


def query(group):
    params = dict(action="query", format="json", formatversion=2, prop="pageprops|extracts",
                  exintro=1, explaintext=1, exchars=420, exlimit=20, ppprop="wikibase_item",
                  titles="|".join(group), maxlag=5)
    request = Request("https://bg.wikipedia.org/w/api.php?" + urlencode(params),
                      headers={"User-Agent": "TrailMesh/0.1 (https://github.com/DarianGanev/TrailMesh; offline guides)"})
    cache = Path(tempfile.gettempdir()) / ("tm-bg-" + hashlib.sha256(request.full_url.encode()).hexdigest() + ".json")
    if not cache.exists():
        with urlopen(request, timeout=30) as response:
            result = json.load(response)["query"]["pages"]
        cache.write_text(json.dumps(result), encoding="utf-8")
        time.sleep(0.65)
    return json.loads(cache.read_text(encoding="utf-8"))


def refresh_articles(places, tags, snapshot):
    from enrich_places import metres, point

    candidates = {}
    for place in places:
        item = tags.get(place["id"], {})
        wiki = snapshot.get(item.get("wikidata"), {}).get("wiki", "")
        for title in titles(place, item):
            candidates.setdefault(title, []).append(place)
        if wiki.startswith("bg:"):
            candidates.setdefault(wiki[3:], []).append(place)
    entries = {}
    pages = []
    names = sorted(candidates)
    for start in range(0, len(names), 20):
        batch = query(names[start:start + 20])
        pages.extend(p for p in batch if p.get("extract") and p.get("pageprops", {}).get("wikibase_item"))
    missing = sorted({p["pageprops"]["wikibase_item"] for p in pages} - set(snapshot))
    for start in range(0, len(missing), 12):
        for key, obj in fetch(missing[start:start + 12]).items():
            if entry := compact(obj):
                snapshot[key] = entry
        time.sleep(1)
    for page in pages:
        qid = page["pageprops"]["wikibase_item"]
        entity = snapshot.get(qid)
        if not entity:
            continue
        intro = " ".join(page["extract"].split())
        for place in candidates.get(page["title"], []):
            key = place["id"]
            linked = tags.get(key, {}).get("wikidata")
            if linked and linked != qid:
                continue
            if not linked:
                term = {"peak": "връх", "hut": "хижа"}.get(place["kind"])
                if not term or term not in intro.lower()[:130]:
                    continue
            if metres(point(place), (entity["lat"], entity["lon"])) > (500 if linked else 200):
                continue
            sentence = intro
            for match in re.finditer(r"(?<=[.!?])\s+(?=[А-Я])", intro):
                part = intro[:match.start()]
                if part.count("(") == part.count(")") and not part.endswith((" г.", " с.", " гр.")):
                    sentence = part
                    break
            if len(sentence) > 310:
                sentence = sentence[:300].rsplit(" ", 1)[0] + "…"
            entries[key] = dict(qid=qid, title=page["title"], intro=sentence, **entity)
    return entries


def download(url):
    request = Request(url, headers={"User-Agent": "TrailMesh/0.1 (https://github.com/DarianGanev/TrailMesh; offline guides)"})
    with urlopen(request, timeout=25) as response:
        return response.read(2_000_000)


def metadata(titles):
    params = dict(action="query", format="json", formatversion=2, prop="imageinfo",
                  iiprop="url|extmetadata", iiurlwidth=500, titles="|".join(titles))
    result = json.loads(download("https://commons.wikimedia.org/w/api.php?" + urlencode(params)))
    return {p["title"]: p["imageinfo"][0] for p in result["query"]["pages"] if p.get("imageinfo")}


def credit(info):
    meta = info["extmetadata"]
    def value(key):
        raw = meta.get(key, {}).get("value", "")
        return " ".join(html.unescape(re.sub("<[^>]+>", "", raw)).split())
    author = value("Artist")
    license = value("LicenseShortName")
    if not author or len(author) > 85 or "machine-readable" in author:
        return None
    if license == "Public domain":
        url = None
    elif re.fullmatch(r"CC BY(-SA)? [1-4]\.0", license):
        url = value("LicenseUrl").replace("http://", "https://")
        if not url.startswith("https://creativecommons.org/licenses/"):
            return None
    else:
        return None
    return dict(credit=author, license=license, licenseURL=url)


def download_photos(root):
    details = json.loads((root / "details.json").read_text(encoding="utf-8"))
    curated = json.loads((root / "places.json").read_text(encoding="utf-8"))
    pending = {key: row for key, row in details.items() if key not in curated and row.get("image")
               and row["kind"] in ("hut", "shelter", "peak") and row["image"].lower().endswith((".jpg", ".jpeg"))}
    def title(row):
        return "File:" + unquote(row["image"].split("File:")[1]).replace("_", " ")
    entries = {}
    names = sorted({title(row) for row in pending.values()})
    for start in range(0, len(names), 8):
        entries.update(metadata(names[start:start + 8]))
        time.sleep(1)
    photos = {}
    for key, row in pending.items():
        info = entries.get(title(row))
        if not info or not (photo := credit(info)):
            continue
        url = info.get("thumburl", "").split("?")[0]
        if urlsplit(url).hostname not in ("thumb.wikimedia.org", "upload.wikimedia.org"):
            continue
        asset = "commons_" + hashlib.sha256(url.encode()).hexdigest()[:16]
        path = root / (asset + ".jpg")
        if not path.exists():
            time.sleep(0.7)
            data = download(url)
            if not data.startswith(b"\xff\xd8") or not data.endswith(b"\xff\xd9") or len(data) > 250_000:
                continue
            path.write_bytes(data)
        photos[key] = dict(asset=asset, source=row["image"], caption=title(row)[5:], **photo)
    (root / "photos.json").write_text(json.dumps(photos, ensure_ascii=False, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(len(photos), "offline photos")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="action", required=True)
    commands.add_parser("photos").add_argument("root", type=Path)
    data = commands.add_parser("wikidata")
    data.add_argument("tags", type=Path)
    data.add_argument("destination", type=Path)
    articles = commands.add_parser("articles")
    articles.add_argument("places", type=Path)
    articles.add_argument("tags", type=Path)
    args = parser.parse_args()
    if args.action == "photos":
        download_photos(args.root)
    elif args.action == "wikidata":
        rows = json.loads(args.tags.read_text(encoding="utf-8"))
        refresh_wikidata(sorted({row["wikidata"] for row in rows.values() if "wikidata" in row}), args.destination)
    else:
        root = Path(__file__).parent
        places = json.loads(args.places.read_text(encoding="utf-8"))["places"]
        tags = json.loads(args.tags.read_text(encoding="utf-8"))
        snapshot = json.loads((root / "wikidata.json").read_text(encoding="utf-8"))
        records = refresh_articles(places, tags, snapshot)
        (root / "articles.json").write_text(json.dumps(records, ensure_ascii=False, sort_keys=True, indent=2) + "\n", encoding="utf-8")
        print(len(records))
