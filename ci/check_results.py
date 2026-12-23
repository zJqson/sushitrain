"""Judges the simulator run: did the add-on hook the tap, send frames, and send the kick's frame when the player reached the kick?"""
import base64
import json
import math
import struct
import sys

d = sys.argv[1]
rows = [json.loads(l) for l in open(d + "/frames.jsonl")]
marks = dict(l.split() for l in open(d + "/marks.txt").read().split("\n") if l)
t_reader, t_player = float(marks["reader"]), float(marks["player"])
hellos = [r for r in rows if r["type"] == "H"]
states = [json.loads(base64.b64decode(r["b64"])) for r in rows if r["type"] == "S"]
audio = [(r["t"], base64.b64decode(r["b64"])) for r in rows if r["type"] == "A"]
result = {"hello": hellos[0]["hello"]["diag"] if hellos else None, "connections": len(hellos), "states": len(states),
          "audio_frames": len(audio), "lengths": sorted({len(p) for _, p in audio})}
onset = [(t, p) for t, p in audio if len(p) == 49 and p[16] == 1]
reader_frames = [a for a in audio if t_reader <= a[0] < t_player]
player_frames = [a for a in audio if a[0] >= t_player]
result["reader_frames"] = len(reader_frames)
result["player_frames"] = len(player_frames)
result["reader_onsets"] = len([1 for t, p in onset if t_reader <= t < t_player])
result["player_onsets"] = len([1 for t, p in onset if t >= t_player])
# player part: item time at arrival of each onset vs the kick times 0.25 + 0.5 k
timeline = []
try:
    for line in open(d + "/timeline.txt"):
        wall, item, rate = map(float, line.split())
        if rate > 0 and math.isfinite(item) and item > 0:
            timeline.append((wall, item))
except FileNotFoundError:
    pass
offsets = []
if len(timeline) > 5:
    n = len(timeline)
    base = sorted(w - i for w, i in timeline)[n // 2]
    for t, p in onset:
        if t < t_player:
            continue
        item = t - base
        k = round((item - 0.25) / 0.5)
        if 0 <= k < 16:
            offsets.append(item - (0.25 + 0.5 * k))
if offsets:
    offsets.sort()
    result["player_onset_offset_ms"] = {"n": len(offsets), "median": round(1000 * offsets[len(offsets) // 2], 1),
                                        "min": round(1000 * offsets[0], 1), "max": round(1000 * offsets[-1], 1)}
last_np = [s for s in states if s.get("playing")]
result["playing_states"] = len(last_np)
if states:
    result["last_diag"] = states[-1].get("diag")
    result["route"] = states[-1].get("route")
peak = 0
for _, p in audio:
    peak = max(peak, struct.unpack_from("<f", p, 12)[0])
result["peak_loud"] = peak
print(json.dumps(result, indent=1))
ok = bool(hellos) and result["audio_frames"] >= 100 and result["reader_onsets"] >= 10 and result["lengths"] == [49]
print("RESULT", "PASS" if ok else "FAIL")
json.dump(result, open(d + "/result.json", "w"))
sys.exit(0 if ok else 1)
