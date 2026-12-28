#!/usr/bin/env bash
# Runs the singleplayer builder mod's JUnit tests (adapter/builder/test) against the real Minecraft server classes, without a server.
#
#   tools/test-builder.sh [JUnit options]      default: --scan-class-path (all tests)
set -euo pipefail
cd "$(dirname "$0")/.."
. tools/deps.sh
server_cp; fabric_cp; junit_cp; asm_cp
CP="$SERVER_CP:$FABRIC_CP:$ASM_CP"
W=build/test-builder; rm -rf "$W"; mkdir -p "$W"
# shellcheck disable=SC2046
compile "$W/main" "$CP" core/src adapter/src adapter/server/src adapter/builder/src $(version_src server)
compile "$W/test" "$W/main:$CP:$JUNIT_CP" adapter/builder/test
if [ $# -eq 0 ]; then set -- --scan-class-path "$PWD/$W/test"; fi
W=$PWD/$W; cd build   # (the game logs to ./logs)
java -Xmx1500m --enable-native-access=ALL-UNNAMED -jar "$JUNIT_CP" execute --disable-banner --details=tree --fail-if-no-tests --class-path "$W/test:$W/main:$CP" "$@"
