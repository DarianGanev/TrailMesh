#!/usr/bin/env bash
set -u

log=$(mktemp) || exit 1
trap 'rm -f -- "$log"' EXIT

./gradlew "$@" 2>&1 | tee "$log"
status=${PIPESTATUS[0]}
if (( status == 0 )); then
  exit 0
fi

if grep -Fq 'Plugin Repositories (could not resolve plugin artifact' "$log"; then
  echo 'Gradle could not download a build plugin. Retrying once.' >&2
elif grep -A 2 'java.lang.AssertionError at MavenArtifactFetcher.java:' "$log" | grep -q 'Caused by: java.io.IOException at HttpURLConnection.java:'; then
  echo 'Robolectric could not download the Android SDK. Retrying once.' >&2
else
  exit "$status"
fi
sleep 5
./gradlew "$@"
