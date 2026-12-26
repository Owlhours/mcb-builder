#!/usr/bin/env python3
"""rowcmp.py <rungA> <rungB> [--ignore col,col]: compares the survival rows of two rungs run by run (build + seed),
column by column (wall_ms, rung and the --ignore columns left out; a column only rung B has, such as a new trailing
column, is not compared). Prints per run 'exact' or the differing columns, then the count of exact rows; exit 1 if any
run differs (rows-identical checks, e.g. clientsurv's new safety columns: every other column must match)."""
import sys, glob, csv, os
ROOT = os.environ.get('ROWS', 'rows')   # (tests: another rows root)
args = sys.argv[1:]
IGN = {'rung', 'wall_ms'}
if '--ignore' in args:
    i = args.index('--ignore'); IGN |= set(args[i + 1].split(',')); del args[i:i + 2]
def load(r):
    rows = {}
    for f in glob.glob(f'{ROOT}/survival/{r}/*.tsv'):
        with open(f) as h:
            for row in csv.DictReader(h, delimiter='\t'): rows[(row['build'], row.get('seed', ''))] = row
    return rows
a, b = load(args[0]), load(args[1])
n = ex = 0
for k in sorted(set(a) & set(b)):
    n += 1
    d = [c for c in a[k] if c not in IGN and a[k].get(c) != b[k].get(c)]
    name = f'{k[0]} s{k[1]}'
    if not d: ex += 1; print(name, 'exact', a[k].get('ticks_real', ''))
    else: print(name, 'DIFF', ' '.join(f"{c}={a[k][c][:40]}|{b[k].get(c, '')[:40]}" for c in d[:8]))
only = len(set(a) ^ set(b))
print(f'exact {ex}/{n}' + (f' ({only} runs in one rung only)' if only else ''))
sys.exit(0 if ex == n and n > 0 else 1)
