"""Fetch short Bulgarian Wikipedia introductions only for geographically matched items."""
import json
import re
import sys
import tempfile
import hashlib
import time
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import Request, urlopen

from enrich_places import metres, point
from refresh_wikidata import fetch, compact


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


def refresh(places, tags, snapshot):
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


if __name__ == "__main__":
    root = Path(__file__).parent
    places = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))["places"]
    tags = json.loads(Path(sys.argv[2]).read_text(encoding="utf-8"))
    snapshot = json.loads((root / "wikidata.json").read_text(encoding="utf-8"))
    records = refresh(places, tags, snapshot)
    (root / "articles.json").write_text(json.dumps(records, ensure_ascii=False, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    print(len(records))
