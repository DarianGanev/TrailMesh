#!/usr/bin/env bash
set -eo pipefail

simulator="$1"
derived_data="$RUNNER_TEMP/$2"
log="$RUNNER_TEMP/$3"
shift 3

export TEST_RUNNER_TRAILMESH_MAP_PACK="$RUNNER_TEMP/Rila/pack"
export TEST_RUNNER_TRAILMESH_MAP_MANIFEST_SHA256="$(cat "$RUNNER_TEMP/Rila/manifest.sha256")"
xcodebuild test -project Product/TrailMesh.xcodeproj -scheme TrailMesh \
  -destination "platform=iOS Simulator,id=$simulator" \
  -derivedDataPath "$derived_data" "$@" \
  ARCHS=arm64 CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO \
  | tee "$log"
grep -Eq 'Executed [1-9][0-9]* tests?, with 0 failures' "$log"
grep -Eq 'testRealGraphColdOpenRouteAndSnapshot.*passed' "$log"
