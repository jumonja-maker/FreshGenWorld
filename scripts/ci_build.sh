#!/usr/bin/env bash
# Retry only a transient Maven rate limit during configuration, never a failed task.
set -euo pipefail
log=$(mktemp)
trap 'rm -f -- "$log"' EXIT
for attempt in 1 2 3; do
  if gradle --no-daemon --console=plain build 2>&1 | tee "$log"; then
    exit 0
  else
    status=$?
  fi
  if (( attempt == 3 )) || grep -q '^> Task ' "$log" ||
     ! grep -Eq 'https://(repo.maven.apache.org|repo1.maven.org)/maven2/' "$log" ||
     ! grep -q 'Received status code 429' "$log"; then
    exit "$status"
  fi
  echo "Maven Central HTTP 429 during configuration. Retrying in $((30 * attempt)) seconds."
  sleep "$((30 * attempt))"
done
