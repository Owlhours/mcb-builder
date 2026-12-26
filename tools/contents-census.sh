#!/usr/bin/env bash
# Counts what the schematics of a corpus hold inside and beside their blocks (dispensers' water buckets, minecarts, signs'
# text ...), by the rule in core/src/mcb/schem/Contents.java. Reads the raw files; writes kinds.tsv, items.tsv, builds.tsv, sources.tsv,
# origins.tsv, errors.tsv and summary.txt (core/src/mcb/schem/ContentsCensus.java says what is in them).
#
#   tools/contents-census.sh <unique.tsv | index.tsv | files.txt> <out dir> [threads]
#
# All folders the list names must be mounted (for the corpus: the whole of /schematics); with more than a fifth of the files missing it stops.
# Try it first: LIMIT=400 reads only the first 400 files, originals before map cuts. Every 200 files it prints whether entity
# positions are read right; a line with LOOK there means they may not be. The same command without LIMIT goes on from there.
# Stopped half way, the same command goes on where it was. HEAP=4g gives it more memory than 1 GB: a second run with it reads
# the files the first found too large (errors.tsv: "too much for the heap"). Needs: bash and a JDK 25, nothing else.
set -euo pipefail
[ $# -ge 2 ] && [ $# -le 3 ] || { echo "usage: $0 <unique.tsv | index.tsv | files.txt> <out dir> [threads]" >&2; exit 2; }
src="$(cd "$(dirname "$0")/.." && pwd)/core/src/mcb/schem"
mkdir -p "$2"
classes=$(mktemp -d); trap 'rm -rf "$classes"' EXIT
javac -nowarn -encoding UTF-8 --release 25 -d "$classes" "$src"/*.java
nice java "-Xmx${HEAP:-1g}" -XX:+UseParallelGC ${LIMIT:+"-Dcensus.limit=$LIMIT"} -cp "$classes" mcb.schem.ContentsCensus "$@"
