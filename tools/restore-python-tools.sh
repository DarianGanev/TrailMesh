#!/usr/bin/env bash
set -euo pipefail

cd "$(git rev-parse --show-toplevel)"
revision=705dfe65a947c7bc4a5039dd75152ca58eeeadd0
if ! git cat-file -e "${revision}^{commit}" 2>/dev/null; then
    git fetch --depth=1 --no-tags origin "$revision"
fi

paths=$(git ls-tree -r --name-only "$revision" -- tools)
missing=()
while IFS= read -r path; do
    if [[ $path == *.py && ! -e $path && ! -L $path ]]; then
        missing+=("$path")
    fi
done <<< "$paths"

if (( ${#missing[@]} )); then
    git restore --source="$revision" --worktree -- "${missing[@]}"
fi
