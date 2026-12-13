#!/usr/bin/env bash
# Pure-model check only: does not launch Minecraft or validate ecological fidelity.
set -euo pipefail
cd "$(dirname "$0")/../.."
source_file=src/core/java/dev/freshgenerator/core/ForestEcology.java
expected=a7e71a02595b328ba4e002fca1abeff762f24134
actual=$(git hash-object "$source_file")
if [ "$actual" != "$expected" ]; then
  printf 'Model changed: expected %s, got %s. Review the check target before reuse.\n' "$expected" "$actual" >&2
  exit 1
fi
tmp=$(mktemp -d "${TMPDIR:-/tmp}/fg-forest-model.XXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
out=${1:-build/reports/forest-supplemental-model-check.json}
mkdir -p "$(dirname "$out")"
"${JAVA_HOME:+$JAVA_HOME/bin/}javac" --release 25 -encoding UTF-8 -sourcepath src/core/java -d "$tmp" "$source_file" research/checks/ForestSupplementalCheck.java
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp "$tmp" ForestSupplementalCheck "$out" "$actual"
