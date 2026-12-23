#!/bin/bash
# Run the add-on inside an iOS simulator against the pretend PC.
set -uo pipefail
exec > >(tee out/test.log) 2>&1
UDID=$(xcrun simctl list devices available -j | python3 ci/pick_sim.py)
echo "simulator $UDID"
xcrun simctl list devices available | grep -i booted || true
xcrun simctl boot "$UDID" || true
xcrun simctl bootstatus "$UDID" -b
for attempt in 1 2; do
  python3 ci/fake_pc.py out/sim/frames.jsonl 75 &
  SERVER=$!
  printf '{"hosts":["127.0.0.1"],"port":21329,"token":"citest","app":"TestHost"}' > out/sim/BeatLink.json
  SIMCTL_CHILD_BEATLINK_CONFIG="$PWD/out/sim/BeatLink.json" xcrun simctl spawn "$UDID" "$PWD/out/sim/test_host" "$PWD/out/sim" &
  APP=$!
  ( sleep 120; kill $APP 2>/dev/null ) &
  WATCH=$!
  wait $APP
  echo "test_host exit $? (attempt $attempt)"
  kill $WATCH 2>/dev/null
  sleep 4
  kill $SERVER 2>/dev/null
  wait $SERVER 2>/dev/null
  if [ -f out/sim/marks.txt ]; then break; fi
  echo "the test program did not start (simulator flake): once more"
done
xcrun simctl spawn "$UDID" log show --last 3m --predicate 'eventMessage CONTAINS "BeatLink"' --style compact 2>/dev/null | tail -40
python3 ci/check_results.py out/sim
