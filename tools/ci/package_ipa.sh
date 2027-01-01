#!/usr/bin/env bash
set -eo pipefail

app="$1"
package_dir="$RUNNER_TEMP/${2}Package"
output_dir="$RUNNER_TEMP/${2}Output"
ipa="$3-unsigned.ipa"

mkdir -p "$package_dir/Payload" "$output_dir"
ditto "$app" "$package_dir/Payload/${app##*/}"
(cd "$package_dir" && ditto -c -k --sequesterRsrc --keepParent Payload "$output_dir/$ipa")
unzip -t "$output_dir/$ipa"
(cd "$output_dir" && shasum -a 256 "$ipa" > SHA256SUMS.txt)
