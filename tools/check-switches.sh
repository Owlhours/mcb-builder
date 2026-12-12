#!/usr/bin/env bash
# The switch rule: every MCB_* environment switch is read by code, has a line in docs/SWITCHES.md, and nothing
# documented is gone. Fails (CI runs this on every push) when a switch is
#   - in Sw.DEFAULTS but no code reads it,
#   - read by code but neither in Sw.DEFAULTS nor in docs/SWITCHES.md (and every default needs its line there too),
#   - named in the docs (docs/, READMEs, NOTES) but no code reads it any more.
# "Read" = in a tracked Java source, the name as a string literal that is the first argument of a call (Sw.env,
# System.getenv, getenv().getOrDefault, envOr, envInt, Ckpt.cand, ...; not Sw's own Map.entry; comment lines and unit tests left out) or a shell/Python read ($MCB_X, ${MCB_X...}, environ "MCB_X").
# Names in the "Read outside this repository" section of docs/SWITCHES.md (the mcb-sim harness) count as read.
# prompts.md is the owner's words as they were said and is not checked.
set -euo pipefail
export LC_ALL=C   # comm and sort need one byte order (a UTF-8 locale made comm report "not in sorted order")
cd "$(dirname "$0")/.."
REG=docs/SWITCHES.md
SW=core/src/mcb/bot/Sw.java
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT

# read by Java code (comment lines dropped; several reads on one line all count)
git ls-files '*.java' | grep -v '/test/' | while read -r f; do [ -f "$f" ] && cat "$f"; done \
    | grep -vE '^\s*(//|\*|/\*)' \
    | grep -oE '[A-Za-z_][A-Za-z0-9_]*\(\s*"MCB_[A-Z0-9_]+"' | grep -v '^entry(' \
    | grep -oE 'MCB_[A-Z0-9_]+' > "$tmp/read" || true
# read by shell or Python code
git ls-files '*.sh' '*.py' | xargs -r cat \
    | grep -vE '^\s*#' \
    | grep -oE '\$\{?MCB_[A-Z0-9_]+|environ(\.get)?\(?\[?\s*"MCB_[A-Z0-9_]+"' \
    | grep -oE 'MCB_[A-Z0-9_]+' >> "$tmp/read" || true
# outside this repository (the harness): the registry's last section
[ -f "$REG" ] || { echo "missing $REG"; exit 1; }
awk '/^## Read outside this repository/{f=1; next} /^## /{f=0} f' "$REG" | grep -oE 'MCB_[A-Z0-9_]+' > "$tmp/outside" || true
cat "$tmp/outside" >> "$tmp/read"
sort -u -o "$tmp/read" "$tmp/read"

grep -oE 'Map\.entry\("MCB_[A-Z0-9_]+"' "$SW" | grep -oE 'MCB_[A-Z0-9_]+' | sort -u > "$tmp/defaults"
# the registry: one table row per switch, first cell `MCB_NAME`
grep -oE '^\| `MCB_[A-Z0-9_]+`' "$REG" | grep -oE 'MCB_[A-Z0-9_]+' | sort -u > "$tmp/registry"
# every name the docs mention (the registry included)
git ls-files '*.md' | grep -vx 'prompts.md' | xargs -r cat | grep -oE 'MCB_[A-Z0-9_]+' | sort -u > "$tmp/docs"

fail=0
report() {  # title file
    if [ -s "$2" ]; then echo "$1:"; sed 's/^/  /' "$2"; fail=1; fi
}
comm -23 "$tmp/defaults" "$tmp/read" > "$tmp/a"
report "in Sw.DEFAULTS but no code reads it (remove the default, or fix the name)" "$tmp/a"
sort -u "$tmp/defaults" "$tmp/registry" | comm -23 "$tmp/read" - > "$tmp/b"
report "read by code but neither in Sw.DEFAULTS nor in $REG (document it there, or remove it)" "$tmp/b"
comm -23 "$tmp/defaults" "$tmp/registry" > "$tmp/c"
report "in Sw.DEFAULTS but without a line in $REG" "$tmp/c"
comm -23 "$tmp/docs" "$tmp/read" > "$tmp/d"
report "named in the docs but no code reads it (take it out of the docs)" "$tmp/d"
[ $fail = 0 ] || exit 1
echo "switch rule holds: $(wc -l < "$tmp/read") switches read ($(wc -l < "$tmp/outside") by the harness), $(wc -l < "$tmp/defaults") with a default, all documented in $REG; no documented switch is gone"
