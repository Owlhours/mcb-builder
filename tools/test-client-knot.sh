#!/usr/bin/env bash
# Runs the client mod's own tests (adapter/client/test-knot): on the real client classes, loaded the way the game loads them
# (Fabric Loader's class loader, all mixins applied: this mod's, Fabric API's and those of the mods it is built against), with no window and no world.
#
#   tools/test-client-knot.sh                     build the client, run all tests
#   tools/test-client-knot.sh HooksTest      only these classes (names without the package, all under mcbc.*)
#
# A run is ended after TEST_LIMIT seconds (default 900) and when it runs out of memory (the server's workers die then, and it would wait for ever).
#
# Needs: what client/build.sh needs.
set -euo pipefail
cd "$(dirname "$0")/.."
. tools/deps.sh
client_cp; fabric_cp; optional_cp; junit_cp; asm_cp
W=build/test-client-knot; rm -rf "$W"; mkdir -p "$W/mod" "$W/test" "$W/game"
# shellcheck disable=SC2046
compile "$W/mod" "$CLIENT_CP:$FABRIC_CP${OPTIONAL_CP:+:$OPTIONAL_CP}" core/src adapter/src adapter/client/src $(version_src client)
python3 tools/modjson.py adapter/client/resources 0-test "$MC" > "$W/mod/fabric.mod.json"
cp adapter/client/resources/*.mixins.json "$W/mod/"; cp -r adapter/client/resources/assets "$W/mod/"
(cd "$W/mod" && jar --create --file ../mod.jar .)
compile "$W/test" "$W/mod:$CLIENT_CP:$FABRIC_CP${OPTIONAL_CP:+:$OPTIONAL_CP}:$JUNIT_CP:$ASM_CP" adapter/client/test-knot
want=" $* "; classes=()
while IFS= read -r c; do
    if [ $# -eq 0 ] || [[ "$want" == *" ${c##*.} "* ]]; then classes+=("$c"); fi
done < <(cd "$W/test" && find . -name '*Test.class' | sed 's|^\./||; s|\.class$||; s|/|.|g' | sort)
[ ${#classes[@]} -gt 0 ] || { echo "no such test: $*" >&2; exit 2; }
WITH=${BARITONE_URL:+$DEPS/$(basename "$BARITONE_URL")}   # (a mod some part is built against and its tests run with: pinned by that part)
GAME_LWJGL=$(ls "$DEPS"/lwjgl-3*.jar 2>/dev/null | tr '\n' ':' || true)   # (the game's own, with its natives, if somebody put it there: *EntrypointTest then starts Tactical View too)
ROOTDIR=$PWD; cd "$W/game"   # (the game writes its logs where it is started)
# (ownWalk, ownMine: of the gathering part, whose tests watch Baritone walk)
run() { [ $# -gt 0 ] || return 0
nice timeout "${TEST_LIMIT:-900}" java -Dmcbc.ownWalk=${OWN_WALK:-off} -Dmcbc.ownMine=${OWN_MINE:-off} -Xmx1500m -XX:+ExitOnOutOfMemoryError -Djava.awt.headless=true -Dfabric.development=true -Dfabric.log.level=warn \
    -Dmixin.debug.export=true "-Dmixin.debug.export.filter=net.minecraft.client.**" \
    -Dfabric.gameJarPath.client="$DEPS/client-$MC.jar" \
    -Dfabric.addMods="$ROOTDIR/$W/mod.jar:$DEPS/fabric-api-$FABRIC_API.jar${WITH:+:$WITH}" \
    -cp "$ROOTDIR/$W/test:$ASM_CP:$FABRIC_CP:$JUNIT_CP:$GAME_LWJGL$CLIENT_CP" KnotTests . "$@"
}
# Each class in a JVM of its own: they put different stand-ins in Baritone's place (a final field, which compiled code keeps
# for good), and the client and the server are one per JVM.
passed=0; failed=0
for c in "${classes[@]}"; do
    walk=; [[ "${c##*.}" == OwnWalk* ]] && walk=on   # (the own walker's tests: with it off they would test nothing)
    mine=; grep -q "Runs with -Dmcbc.ownMine=tunnel" "$ROOTDIR/adapter/client/test-knot/${c//.//}.java" && mine=tunnel   # (the miner's: it is off by default)
    OWN_MINE=${mine:-${OWN_MINE:-off}} OWN_WALK=${walk:-${OWN_WALK:-off}} run "$c" > "$ROOTDIR/$W/$c.log" 2>&1 && rc=0 || rc=$?
    line=$(grep "^client tests: " "$ROOTDIR/$W/$c.log" | tail -1 || true)
    if [ -z "$line" ]; then echo "$c: ended without a result (exit $rc), see $W/$c.log"; tail -5 "$ROOTDIR/$W/$c.log"; failed=$((failed + 1)); continue; fi
    n=($(grep -o '[0-9]*' <<< "$line")); passed=$((passed + n[0])); failed=$((failed + n[1]))
    echo "$c: ${line#client tests: }"
    [ $rc -eq 0 ] || sed -n '/^Failures (/,$p' "$ROOTDIR/$W/$c.log"
done
echo "client tests: $passed passed, $failed failed"
[ "$failed" -eq 0 ] && [ "$passed" -gt 0 ]
