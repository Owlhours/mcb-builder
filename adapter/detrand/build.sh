#!/usr/bin/env bash
# Builds detrand.jar (MCB_DETRAND, see DetRand in adapter/headless): a -javaagent that makes item drops in the headless
# harness repeatable. Needs the 26.2 server classpath (mcb-sim harness/mc-classpath.sh) and a JDK 25 (java.lang.classfile).
# Usage: adapter/detrand/build.sh <mc-classpath> [out.jar]   (default out: adapter/detrand/detrand.jar)
set -euo pipefail
cd "$(dirname "$0")"
CP=${1:?mc classpath}; OUT=${2:-$PWD/detrand.jar}
T=$(mktemp -d); trap 'rm -rf $T' EXIT
javac -nowarn -cp "$CP" -d $T DetRandAgent.java DetRandHook.java
jar cfm "$OUT" man.txt -C $T .
echo "$OUT"
