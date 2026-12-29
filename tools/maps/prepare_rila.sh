#!/usr/bin/env bash
# Run on Ubuntu 24.04. Outputs remain outside the checkout.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT=$(realpath -m "${1:?usage: prepare_rila.sh /absolute/output}")
bash "$ROOT/tools/restore-python-tools.sh"
mkdir -p "$OUT/work" "$OUT/pack" "$OUT/release-assets"
PM_SHA=3ed7dbf4ec2e6dfe5e25b6f70d1ffc932729f93c86db353bf514dd71010a312f
IMAGE=ghcr.io/valhalla/valhalla:3.9.2@sha256:1c68a8c0f870a018b3b04dddee4b21ef2f41d24bbda68fa7b48e2bee053d5eef
REGION=${2:-rila}
case "$REGION" in rila|pirin|vitosha) ;; *) exit 2 ;; esac
META="$ROOT/tools/maps/$REGION-metadata.json"
BBOX=$(python3 -c 'import json,sys; print(",".join(str(x/1e7) for x in json.load(open(sys.argv[1]))["boundsE7"]))' "$META")
cd "$OUT/work"
python3 "$ROOT/tools/maps/fetch_pbf.py" bulgaria.osm.pbf
osmium extract --bbox "$BBOX" --set-bounds --strategy complete_ways --overwrite bulgaria.osm.pbf -o rila.osm.pbf
osmium fileinfo --json rila.osm.pbf > "$OUT/osm-fileinfo.json"
curl --fail --location --retry 3 https://github.com/protomaps/go-pmtiles/releases/download/v1.31.2/go-pmtiles_1.31.2_Linux_x86_64.tar.gz -o pmtiles.tgz
echo "$PM_SHA  pmtiles.tgz" | sha256sum -c -
tar xzf pmtiles.tgz pmtiles
python3 "$ROOT/tools/maps/prepare_tilemaker.py" "$ROOT/tools/maps/upstream" "$OUT/work"
tilemaker --input rila.osm.pbf --bbox "$BBOX" --output rila.mbtiles --config config.json --process process.lua
python3 "$ROOT/tools/maps/validate_mbtiles.py" rila.mbtiles "$META" > "$OUT/mbtiles-evidence.json"
./pmtiles convert rila.mbtiles "$OUT/pack/map.pmtiles"
./pmtiles verify "$OUT/pack/map.pmtiles"
./pmtiles show "$OUT/pack/map.pmtiles" --metadata > "$OUT/map-metadata.json"
cp -R "$ROOT/tools/maps/assets/." "$OUT/pack/"
cp "$ROOT/tools/maps/style.json" "$OUT/pack/style.json"
cp "$ROOT/tools/maps/upstream/NOTICE.txt" "$OUT/pack/licenses/Tilemaker-OpenMapTiles.txt"
if [[ $REGION == rila ]]; then
  python3 "$ROOT/tools/maps/extract_places.py" rila.osm.pbf "$OUT/pack/places.json" "$OUT/route-smoke.json"
else
  python3 "$ROOT/tools/maps/mountain_places.py" "$META" "$OUT"
fi
python3 "$ROOT/tools/maps/enrich_places.py" rila.osm.pbf "$OUT/pack/places.json" "$OUT/pack/details.json"
python3 "$ROOT/tools/maps/routing_elevation.py" "$OUT/work"
request=$(python3 - "$OUT/route-smoke.json" <<'PYTHON'
import json
import sys
from pathlib import Path

smoke = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
locations = [
    {"lat": point["latE7"] / 1e7, "lon": point["lonE7"] / 1e7, "search_cutoff": 100}
    for point in (smoke["from"], smoke["to"])
]
print(json.dumps({
    "locations": locations,
    "costing": "pedestrian",
    "units": "kilometers",
    "costing_options": {
        "pedestrian": {"max_hiking_difficulty": smoke["maximumHikingDifficulty"], "use_ferry": 0}
    },
}))
PYTHON
)
docker pull "$IMAGE"
docker run --rm --network none --entrypoint bash -v "$OUT:/data" "$IMAGE" -euc '
  valhalla_build_config --mjolnir-tile-dir /tmp/routing-tiles --mjolnir-tile-extract /tmp/routing.tar \
    --additional-data-elevation /data/work/routing-elevation > /tmp/valhalla.json
  valhalla_build_tiles -j 1 -c /tmp/valhalla.json /data/work/rila.osm.pbf
  valhalla_build_extract -c /tmp/valhalla.json
  valhalla_build_config --mjolnir-tile-dir /tmp/no-tiles --mjolnir-tile-extract /tmp/routing.tar > /tmp/offline.json
  valhalla_service /tmp/offline.json route "$1" > /data/routing-build-smoke.json
  cp /tmp/routing.tar /data/pack/routing.tar
' bash "$request"
python3 - "$OUT/routing-build-smoke.json" "$REGION" <<'PYTHON'
import json
import sys
from pathlib import Path

route = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
summary = route.get("trip", {}).get("summary", {})
# The pinned hut-to-summit route took about 62 minutes without a height grid.
km, seconds = summary.get("length", 0), summary.get("time", 0)
valid = {"rila": 4.0 < km < 4.3 and 6900 < seconds < 9000,
         "pirin": 2 < km < 10 and 3600 < seconds < 21600,
         "vitosha": 2 < km < 10 and 1800 < seconds < 14400}
if not valid[sys.argv[2]]:
    raise SystemExit(f"Unexpected elevated routing smoke result: {route.get('error', summary)}")
print(f"Elevated offline route: {summary['length']} km, {summary['time']} s")
PYTHON
# Root supplies real, licensed DEM pipeline; terrain is optional until that step succeeds.
if [[ -f "$ROOT/tools/maps/terrain.py" ]]; then
  lock=()
  if [[ $REGION == rila ]]; then lock=(--lock "$ROOT/tools/maps/terrain-lock.json"); fi
  IFS=, read -ra bounds <<< "$BBOX"
  python3 "$ROOT/tools/maps/terrain.py" "$OUT/work/terrain.mbtiles" --bounds "${bounds[@]}" "${lock[@]}" --write-lock "$OUT/terrain-evidence.json"
  ./pmtiles convert "$OUT/work/terrain.mbtiles" "$OUT/pack/terrain.pmtiles"
  ./pmtiles verify "$OUT/pack/terrain.pmtiles"
fi
python3 "$ROOT/tools/maps/finalize.py" "$OUT" "$ROOT"
node "$ROOT/tools/maps/validate-style.cjs" "$OUT/pack/style.json"
cp "$OUT/route-smoke.json" "$OUT/smoke.json"
python3 "$ROOT/tools/maps/pack.py" "$OUT/pack" "$META" | tee "$OUT/manifest.sha256"
python3 - "$OUT" "$REGION" <<'PY'
import json,pathlib,shutil,sys
p=pathlib.Path(sys.argv[1]); m=json.loads((p/'pack/manifest.json').read_text())
for f in m['files']: shutil.copyfile(p/'pack'/f['path'],p/'release-assets'/f['asset'])
shutil.copyfile(p/'pack/manifest.json',p/'release-assets/manifest.json')
asset = sys.argv[2] + '-source.osm.pbf'
shutil.copyfile(p/'work/rila.osm.pbf', p/'release-assets'/asset)
file = p/'build-evidence.json'
evidence = json.loads(file.read_bytes())
evidence['source'].update(boundsE7=m['boundsE7'], extractAsset=asset)
file.write_text(json.dumps(evidence, sort_keys=True))
PY
