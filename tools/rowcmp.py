#!/usr/bin/env python3
"""rowcmp.py <rungA> <rungB>: compares the survival rows of two rungs build by build, column by column (wall_ms, rung
ignored). Prints per build 'exact' or the differing columns, then the count of exact rows."""
import sys, glob, csv
IGN = {'rung', 'wall_ms'}
def load(r):
    rows = {}
    for f in glob.glob(f'/work/rows/survival/{r}/*.tsv'):
        with open(f) as h:
            for row in csv.DictReader(h, delimiter='\t'): rows[row['build']] = row
    return rows
a, b = load(sys.argv[1]), load(sys.argv[2])
n = ex = 0
for k in sorted(set(a) & set(b)):
    n += 1
    d = [c for c in a[k] if c not in IGN and a[k].get(c) != b[k].get(c)]
    if not d: ex += 1; print(k, 'exact', a[k]['ticks_real'])
    else: print(k, 'DIFF', ' '.join(f"{c}={a[k][c][:40]}|{b[k].get(c, '')[:40]}" for c in d[:8]))
print(f'exact {ex}/{n}')
