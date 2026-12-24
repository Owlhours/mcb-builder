#!/usr/bin/env bash
# Runs the client mod's JUnit tests (adapter/client/test) against the real Minecraft classes, without a window or a server.
# A part of the mod kept elsewhere may bring stand-ins of its own classes in adapter/client/test-stubs: they come first on the class path.
#
#   tools/test-client.sh [JUnit options]      default: --scan-class-path (all tests)
set -euo pipefail
cd "$(dirname "$0")/.."
. tools/deps.sh
client_cp; fabric_cp; optional_cp; junit_cp; asm_cp   # (asm: a test that touches FabricLoader)
CP="$CLIENT_CP:$FABRIC_CP${OPTIONAL_CP:+:$OPTIONAL_CP}:$ASM_CP"
W=build/test-client; rm -rf "$W"; mkdir -p "$W"
# shellcheck disable=SC2046
compile "$W/main" "$CP" core/src adapter/src adapter/client/src $(version_src client)
compile "$W/test" "$W/main:$CP:$JUNIT_CP" adapter/client/test $(ls -d adapter/client/test-stubs 2>/dev/null)
if [ $# -eq 0 ]; then set -- --scan-class-path "$PWD/$W/test"; fi
# (run inside build/: the game logs to ./logs)
R=$PWD; W=$R/$W; cd "$R/build"
run() { java -Xmx1500m --enable-native-access=ALL-UNNAMED "$@"; }
rc=0
# (a part of the mod kept elsewhere may have tools/*.client-options, Java and JUnit options for this run, one a line, and tools/*.client-runs, further runs)
FIRST=(); for f in "$R"/tools/*.client-options; do [ ! -f "$f" ] || mapfile -t -O "${#FIRST[@]}" FIRST < "$f"; done
JAVA=(); FILTER=(); for o in "${FIRST[@]}"; do if [[ $o == -D* ]]; then JAVA+=("$o"); else FILTER+=("$o"); fi; done
run "${JAVA[@]}" -jar "$JUNIT_CP" execute --disable-banner --details=tree "${FILTER[@]}" --class-path "$W/test:$W/main:$CP" "$@" || rc=1
for f in "$R"/tools/*.client-runs; do [ ! -f "$f" ] || . "$f"; done
exit $rc
