#!/usr/bin/env bash
# Materialize the exact two public releases used by the Android store test.
set -euo pipefail
out=${1:?missing output directory}
catalog="$(dirname "$0")/../../apps/shared/guides/regions.json"
for id in pirin vitosha; do
  read -r revision hash < <(jq -r --arg id "$id" '.[] | select(.id == $id) | [.revision,.hash] | @tsv' "$catalog")
  url="https://github.com/DarianGanev/TrailMesh/releases/download/maps-$id-$revision"
  dir="$out/TrailMesh-$id-region/pack"
  mkdir -p "$dir"
  curl -fsSL --retry 3 "$url/manifest.json" -o "$dir/manifest.json"
  echo "$hash  $dir/manifest.json" | sha256sum -c -
  jq -r '.files[] | [.asset,.path,.sha256] | @tsv' "$dir/manifest.json" |
  while IFS=$'\t' read -r asset path digest; do
    [[ "$path" != /* && "$path" != *..* ]]
    curl -fsSL --retry 3 --create-dirs "$url/$asset" -o "$dir/$path"
    echo "$digest  $dir/$path" | sha256sum -c -
  done
done
