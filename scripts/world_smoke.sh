#!/usr/bin/env bash
# Disposable 26.4 server. The 26.3 worktree comparison is archived separately.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/reports/integration
run=$(mktemp -d "$PWD/build/smoke-264.XXXXXXXX")
trap 'rm -rf -- "$run"' EXIT
log=build/reports/integration/world-264.log
printf 'eula=true\n' > "$run/eula.txt"
cat > "$run/server.properties" <<'PROPS'
level-name=smoke-264
level-seed=42
level-type=minecraft:normal
generate-structures=true
online-mode=false
server-ip=127.0.0.1
server-port=0
view-distance=2
simulation-distance=2
max-tick-time=600000
spawn-protection=0
PROPS
if ! FRESHGENERATOR_SMOKE=true FG_SMOKE_264=true FG_SMOKE_RUN_DIR="$run" \
    timeout --signal=QUIT --kill-after=15s 900s gradle --no-daemon --console=plain runServer > "$log" 2>&1 ||
    ! grep -q 'FRESHGENERATOR_264_VERIFY_PASS' "$log" || grep -q 'FRESHGENERATOR_WORLD_FAIL' "$log"; then
  tail -n 120 "$log"
  exit 1
fi
grep 'FRESHGENERATOR_264_VERIFY_PASS' "$log"
