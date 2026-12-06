#!/usr/bin/env python3
"""probecmp.py <a.probe> <b.probe>: first tick at which each probe column differs."""
import sys
a=[l.split() for l in open(sys.argv[1]) if not l.startswith('#')]
b=[l.split() for l in open(sys.argv[2]) if not l.startswith('#')]
names="tag tick gametime levelrand randvalue playerrand chunks entities blockticks fluidticks px py pz".split()
first={}
for x,y in zip(a,b):
  for i,n in enumerate(names):
    if i<len(x) and i<len(y) and x[i]!=y[i] and n not in first: first[n]=(x[1],x[i],y[i])
print(f'lines {len(a)}/{len(b)}', 'identical' if not first else '')
for n in names:
  if n in first: print(' ', n, 'first diff at tick', first[n][0], first[n][1:])
