#!/usr/bin/env python3
"""speed.py <rungA> <rungB>: wall_ms and ticks of common builds (sum, ratio B/A, ms per tick)."""
import sys, glob, csv
def load(r):
    rows = {}
    for f in glob.glob(f'/work/rows/survival/{r}/*.tsv'):
        for row in csv.DictReader(open(f), delimiter='\t'): rows[row['build']] = row
    return rows
a, b = load(sys.argv[1]), load(sys.argv[2]); ks = sorted(set(a) & set(b))
wa = sum(int(a[k]['wall_ms']) for k in ks); wb = sum(int(b[k]['wall_ms']) for k in ks)
ta = sum(int(a[k]['ticks_real']) for k in ks); tb = sum(int(b[k]['ticks_real']) for k in ks)
print(f'{len(ks)} builds: wall {wa/1000:.0f}s vs {wb/1000:.0f}s (x{wb/wa:.2f}); ticks {ta} vs {tb}; ms/tick {wa/ta:.1f} vs {wb/tb:.1f} (x{(wb/tb)/(wa/ta):.2f})')
