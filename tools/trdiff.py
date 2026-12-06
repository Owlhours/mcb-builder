#!/usr/bin/env python3
"""trdiff.py <a.mcbt> <b.mcbt> [streams]: first differing row per stream of two MCB traces (simsurv DET)."""
import sys
sys.path.insert(0, '/work/tools')
from mcbt import Trace
a, b = Trace(sys.argv[1]), Trace(sys.argv[2])
names = sys.argv[3].split(',') if len(sys.argv) > 3 else list(a.streams)
for s in names:
    if s not in a.streams or s not in b.streams: print(s, 'missing'); continue
    ra, rb = list(a.rows(s)), list(b.rows(s))
    for i in range(max(len(ra), len(rb))):
        x = ra[i] if i < len(ra) else None; y = rb[i] if i < len(rb) else None
        if x != y:
            print(f"{s:14s} rows {len(ra)}/{len(rb)} first diff at row {i}:\n   a {x}\n   b {y}"); break
    else: print(f"{s:14s} rows {len(ra)} identical")
