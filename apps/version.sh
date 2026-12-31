#!/bin/sh
set -eu

# Only product tags count. Map data and routing libraries have separate releases.
if [ "$(git rev-parse --is-shallow-repository)" = true ]; then
    echo "Fetch full history and tags with git fetch --unshallow --tags before building." >&2
    exit 1
fi

tag=$(git describe --tags --abbrev=0 --match 'v[0-9]*.[0-9]*.[0-9]*' HEAD)
version=${tag#v}
if ! printf '%s\n' "$version" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+(-[a-zA-Z0-9]+([.-][a-zA-Z0-9]+)*)?$'; then
    echo "Invalid TrailMesh version tag: $tag" >&2
    exit 1
fi
# A stable release can promote the same commit as the last beta.
stable="v${version%%-*}"
if [ "$tag" != "$stable" ] && [ "$(git tag --points-at "$tag^{}" --list "$stable")" = "$stable" ]; then
    version=${stable#v}
fi
build=$(git rev-list --count HEAD)

if [ "$#" -eq 0 ]; then
    echo "$version $build"
else
    # iOS requires a numeric short version. Settings shows the full tag.
    sed -e "s/@VERSION@/$version/g" \
        -e "s/@SHORT_VERSION@/${version%%-*}/g" \
        -e "s/@BUILD@/$build/g" "$1" > "$2"
fi
