#!/bin/bash
# Push the results to the results branch (this is how the PC fetches them).
set -uo pipefail
R=$(mktemp -d)
mkdir -p "$R/sim"
cp out/BeatLink.dylib out/build.log out/test.log "$R/" 2>/dev/null
cp out/sim/frames.jsonl out/sim/timeline.txt out/sim/marks.txt out/sim/result.json "$R/sim/" 2>/dev/null
cd "$R"
git init -q
git config user.name builder
git config user.email builder@localhost
git checkout -q -b beatlink-results
git add -A
git commit -q -m "run $GITHUB_SHA"
git push -q -f "https://x-access-token:${GH_PUSH_TOKEN}@github.com/${GITHUB_REPOSITORY}.git" beatlink-results && echo published
