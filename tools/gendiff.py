#!/usr/bin/env python3
"""gendiff.py <a.bin.gz> <b.bin.gz>: cell differences of two DetProbe block dumps (block ids by name, positions)."""
import sys, gzip, struct, collections
def load(p):
    d = gzip.open(p).read(); h = struct.unpack('>6i', d[:24]); return h, memoryview(d)[24:].cast('B')
ha, a = load(sys.argv[1]); hb, b = load(sys.argv[2]); assert ha == hb
cx0, cz0, cx1, cz1, miny, maxy = ha
names = {}
for l in open('/data/reference/mc/states.tsv'):
    p = l.rstrip('\n').split('\t')
    if p[0].isdigit(): names[int(p[0])] = p[1] if len(p) > 1 else p[0]
A = struct.unpack('>%dH' % (len(a) // 2), a); B = struct.unpack('>%dH' % (len(b) // 2), b)
nsec = (len(A) // ((cx1 - cx0 + 1) * (cz1 - cz0 + 1))) // 4096
per = nsec * 4096
pairs = collections.Counter(); diffs = []
for i in range(len(A)):
    if A[i] != B[i]:
        c, r = divmod(i, per); s, r = divmod(r, 4096); y, r = divmod(r, 256); z, x = divmod(r, 16)
        cx, cz = cx0 + c // (cz1 - cz0 + 1), cz0 + c % (cz1 - cz0 + 1)
        diffs.append((cx * 16 + x, miny + s * 16 + y, cz * 16 + z, A[i], B[i]))
        pairs[(names.get(A[i], A[i]).split('[')[0], names.get(B[i], B[i]).split('[')[0])] += 1
print('cells differing', len(diffs))
for k, v in pairs.most_common(25): print(f'  {v:6d}  {k[0]} -> {k[1]}')
for d in diffs[:15]: print('  ', d[:3], names.get(d[3]), '|', names.get(d[4]))
