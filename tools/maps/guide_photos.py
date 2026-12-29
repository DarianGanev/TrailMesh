"""Fetch small licensed Commons previews for a reviewed release of the guide."""
import hashlib
import html
import json
import re
import sys
import time
from pathlib import Path
from urllib.parse import unquote, urlencode, urlsplit
from urllib.request import Request, urlopen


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


def main(root):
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
    main(Path(sys.argv[1]))
