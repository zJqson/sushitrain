import json, sys
best = None
for runtime, devices in json.load(sys.stdin)["devices"].items():
    if "iOS-" not in runtime:
        continue
    version = tuple(int(x) for x in runtime.split("iOS-")[1].split("-"))
    for d in devices:
        if d.get("isAvailable") and "iPhone" in d["name"] and (best is None or version > best[0]):
            best = (version, d["udid"], d["name"])
print(best[1] if best else "")
