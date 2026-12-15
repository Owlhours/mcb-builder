#!/usr/bin/env bash
# MCB today (b2parity stage 1): converts every replay trace (.mcbt) of a directory into a B2P execution trace and
# counts per build how often the old planner's execution breaks the invariants of the b2parity SPEC
# (core/src/mcb/b2p/README.md lists the columns).
#
#   tools/b2p_today.sh TRACE_DIR OUT_DIR [JOBS]      -> OUT_DIR/<build>.b2p.gz, OUT_DIR/convert.log, OUT_DIR/today.tsv
#
# JOBS (default 4): parallel conversions. The report runs in one JVM (-Xmx from B2P_XMX, default 4g).
# Needs: python3, a JDK 25.
set -euo pipefail
cd "$(dirname "$0")/.."
[ $# -ge 2 ] || { sed -n '2,9p' "$0"; exit 2; }
IN=$1 OUT=$2 J=${3:-4}
mkdir -p "$OUT" build/b2p
javac -d build/b2p core/src/mcb/b2p/*.java
ls "$IN"/*.mcbt | xargs -P "$J" -I{} sh -c 'b=$(basename "{}" .mcbt); python3 tools/b2p_fromtrace.py "{}" "'"$OUT"'/${b%%__*}.b2p.gz" --summary' > "$OUT/convert.log"
java -Xmx"${B2P_XMX:-4g}" -cp build/b2p mcb.b2p.ExecReport "$OUT"/*.b2p.gz > "$OUT/today.tsv"
tail -2 "$OUT/today.tsv"
