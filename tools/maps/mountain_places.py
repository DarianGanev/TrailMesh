"""Index named map features and choose a known hut-to-summit routing check."""
import json
from pathlib import Path
import sys

import extract_places
from pack import encode, validate_places

ENDPOINTS = {
    "pirin": ("way/437122447", "node/274078063"),
    "vitosha": ("way/55188093", "node/26862677"),
}


def build(metadata, output):
    bounds = metadata["boundsE7"]
    extract_places.BOUNDS = bounds
    handler = extract_places.Places()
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
    for key, place in (("from", hut), ("to", peak)):
        smoke[key] = {axis: place[axis] for axis in ("latE7", "lonE7")}
    (output / "pack/places.json").write_bytes(encode(doc))
    (output / "route-smoke.json").write_bytes(encode(smoke))


if __name__ == "__main__":
    build(json.loads(Path(sys.argv[1]).read_bytes()), Path(sys.argv[2]))
