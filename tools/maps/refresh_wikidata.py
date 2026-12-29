"""Refresh the optional Wikidata snapshot separately from reproducible map builds."""
import json
import sys
import time
from pathlib import Path
from urllib.parse import urlencode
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


def refresh(ids, destination):
    results = {}
    for start in range(0, len(ids), 15):
        group = ids[start:start + 15]
        for key, entity in fetch(group).items():
            if key in group and (entry := compact(entity)):
                results[key] = entry
        time.sleep(1)
    destination.write_text(json.dumps(results, ensure_ascii=False, sort_keys=True, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    rows = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
    refresh(sorted({row["wikidata"] for row in rows.values() if "wikidata" in row}), Path(sys.argv[2]))
