#!/usr/bin/env python3
"""modjson.py RESOURCES VERSION MINECRAFT: prints the client mod's fabric.mod.json: RESOURCES/fabric.mod.json with the
parts in RESOURCES/fabric.mod.d/*.json added, in name order, and ${version} and ${minecraft} filled in.
A jar has one fabric.mod.json; a part is what an optional side of the mod adds to it: objects are merged key by key,
lists and the description get longer, any other value that is there already must be the same."""
import glob, json, os, sys


def add(a, b, at=""):
    for k, v in b.items():
        where = f"{at}/{k}"
        if k not in a:
            a[k] = v
        elif isinstance(a[k], dict) and isinstance(v, dict):
            add(a[k], v, where)
        elif isinstance(a[k], list) and isinstance(v, list) or where == "/description":
            a[k] = a[k] + v
        elif a[k] != v:
            sys.exit(f"modjson: two values for {where}: {a[k]!r} and {v!r}")
    return a


def read(p):
    with open(p, encoding="utf-8") as f:
        return json.load(f)


res, version, minecraft = sys.argv[1:4]
mod = read(os.path.join(res, "fabric.mod.json"))
for part in sorted(glob.glob(os.path.join(glob.escape(res), "fabric.mod.d", "*.json"))):
    add(mod, read(part))
print(json.dumps(mod, indent=2, ensure_ascii=False).replace("${version}", version).replace("${minecraft}", minecraft))
