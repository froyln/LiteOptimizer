#!/usr/bin/env bash
# Benchmark Minecraft 1.12.2 + LiteLoader boot time and CPU usage (boot pillar OFF vs ON)
# inside the isolated headless Sway desktop (~/Dev/ai-desktop.sh) via MultiMC.
#
# Launches the MultiMC instance (default: "1.12.2") N times per mode, exits on the first
# GuiMainMenu frame, and prints wall-clock time, Minecraft.init() time, total CPU time, and
# average core utilization. Restores instance.cfg, liteoptimizer.json, and mods on exit.
#
# Non-boot options use their defaults unless --all-off-baseline is set.
# liteoptimizer.json must be absent or a regular file (not a symlink).
# If launch succeeds but no JVM exit or crash is observed, allow up to 120 seconds for output.
# Usage: tools/boot-bench.sh [runs=3] [--only <boot_key>] [--all-off-baseline] [--instance <id>]
set -euo pipefail

RUNS=3; ONLY=""; ALL_OFF_BASE=0; INSTANCE="1.12.2"
while [ $# -gt 0 ]; do
  case "$1" in
    --only) ONLY=$2; shift 2 ;;
    --all-off-baseline) ALL_OFF_BASE=1; shift ;;
    --instance) INSTANCE=$2; shift 2 ;;
    *) RUNS=$1; shift ;;
  esac
done

AI_DESKTOP="$HOME/Dev/ai-desktop.sh"
[ -x "$AI_DESKTOP" ] || { echo "Isolated desktop script not found: $AI_DESKTOP" >&2; exit 1; }

INSTANCE_DIR="$HOME/.local/share/multimc/instances/$INSTANCE"
MC="$INSTANCE_DIR/minecraft"
CFG="$INSTANCE_DIR/instance.cfg"
OPT="$MC/liteconfig/common/liteoptimizer.json"
MODS_DIR="$MC/mods/1.12.2"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$ROOT/run/bootbench"

[ -d "$MODS_DIR" ] || { echo "MultiMC instance mods dir not found: $MODS_DIR" >&2; exit 1; }
litemod=""
for candidate in "$ROOT"/build/libs/liteoptimizer-liteloader-*.litemod; do
  [ -f "$candidate" ] || continue
  if [ -z "$litemod" ] || [ "$candidate" -nt "$litemod" ]; then
    litemod="$candidate"
  fi
done
[ -n "$litemod" ] || { echo "No litemod in build/libs/ - run ./gradlew build --offline first." >&2; exit 1; }

if [[ -L "$OPT" || ( -e "$OPT" && ! -f "$OPT" ) ]]; then
  echo "[boot-bench] expected a regular config file: $OPT" >&2
  exit 1
fi

# Stage snapshots before mutating the instance. Even a partial copy belongs to cleanup.
BACKUP="$(mktemp -d)"
OLD_MODS_BAK="$BACKUP/mods"
INSTALLED="$MODS_DIR/${litemod##*/}"
CONFIGS_ACTIVE=0; INSTALL_STARTED=0; HAD_OPT=0
cleanup() {
  local status=$? failed=0 f
  if [ "$CONFIGS_ACTIVE" -eq 1 ]; then
    mv -fT "$BACKUP/instance.cfg" "$CFG" || failed=1
    if [ "$HAD_OPT" -eq 1 ]; then
      mv -fT "$BACKUP/liteoptimizer.json" "$OPT" || failed=1
    else
      rm -f "$OPT" || failed=1
    fi
  else
    rm -f "$BACKUP/instance.cfg" "$BACKUP/liteoptimizer.json" || failed=1
  fi
  if [ "$INSTALL_STARTED" -eq 1 ]; then
    rm -f "$INSTALLED" || failed=1
  fi
  shopt -s nullglob nocaseglob
  for f in "$OLD_MODS_BAK"/*.litemod; do
    mv -fT "$f" "$MODS_DIR/${f##*/}" || failed=1
  done
  shopt -u nullglob nocaseglob
  rm -f "$BACKUP/launch-start" || failed=1
  if [ -d "$OLD_MODS_BAK" ]; then
    rmdir "$OLD_MODS_BAK" || failed=1
  fi
  rmdir "$BACKUP" || failed=1
  if [ "$failed" -ne 0 ]; then
    echo "[boot-bench] cleanup incomplete; check $INSTANCE_DIR and $BACKUP" >&2
    if [ "$status" -eq 0 ]; then status=1; fi
  fi
  exit "$status"
}
trap cleanup EXIT

snapshot() {
  local status
  cp -p "$1" "$2" || {
    status=$?
    echo "[boot-bench] could not snapshot config: $1" >&2
    exit "$status"
  }
}
snapshot "$CFG" "$BACKUP/instance.cfg"
if [ -f "$OPT" ]; then
  snapshot "$OPT" "$BACKUP/liteoptimizer.json"
  HAD_OPT=1
fi

if ! "$AI_DESKTOP" status >/dev/null 2>&1; then
  "$AI_DESKTOP" start >/dev/null
fi
mkdir "$OLD_MODS_BAK"
shopt -s nullglob nocaseglob
for f in "$MODS_DIR"/liteoptimizer*.litemod; do
  if [[ -f "$f" || -L "$f" ]]; then
    mv "$f" "$OLD_MODS_BAK/"
  fi
done
shopt -u nullglob nocaseglob
INSTALL_STARTED=1
cp -T "$litemod" "$INSTALLED"
mkdir -p "$OUT"
CONFIGS_ACTIVE=1

write_config() {  # $1 = off|on
  python3 - "$1" "$ONLY" "$ALL_OFF_BASE" "$OPT" "$ROOT/src/main/java/dev/froyln/liteoptimizer/config/Option.java" <<'PY'
import json, os, re, sys
mode, only, all_off, path, options = sys.argv[1], sys.argv[2], sys.argv[3] == "1", sys.argv[4], sys.argv[5]
with open(options) as f:
    keys = re.findall(r'^\s*[A-Z_0-9]+\("([a-z_0-9]+)",\s*(null|[A-Z_]+),\s*(true|false),', f.read(), re.M)
cfg = {}
for k, pillar, default in keys:
    if k == "boot" or pillar == "BOOT":
        cfg[k] = mode == "on" and (k == "boot" or not only or k == only)
    else:
        cfg[k] = not all_off and default == "true"
os.makedirs(os.path.dirname(path), exist_ok=True)
with open(path, "w") as f:
    json.dump(cfg, f, indent=2)
PY
}

fresh_client_crash() {
  local report
  for report in "$MC"/crash-reports/crash-*-client.txt; do
    [[ -f "$report" && "$report" -nt "$BACKUP/launch-start" ]] && return 0
  done
  return 1
}

run_one() {  # $1 = label
  local label=$1
  rm -f "$MC/bench/boot-$label.txt"
  local jvm="-Dliteoptimizer.bootbench=$label -Dliteoptimizer.bootbench.quit=1"
  python3 - "$CFG" "$jvm" <<'PY'
import sys, re
path, jvm = sys.argv[1], sys.argv[2]
text = open(path).read()
def setkv(text, key, value):
    if re.search(r"(?m)^" + key + "=", text):
        return re.sub(r"(?m)^" + key + "=.*$", key + "=" + value, text)
    return text + "\n" + key + "=" + value + "\n"
text = setkv(text, "OverrideJavaArgs", "true")
text = setkv(text, "JvmArgs", jvm)
open(path, "w").write(text)
PY
  if pgrep -f "liteoptimizer.bootbench=" >/dev/null; then
    echo "[boot-bench] another bootbench game process is already running" >&2; exit 4
  fi
  touch "$BACKUP/launch-start"
  local launch_status
  "$AI_DESKTOP" exec multimc -l "$INSTANCE" -o -n BootBenchTester >/dev/null 2>&1 || {
    launch_status=$?
    echo "[boot-bench] launcher failed for '$label' (exit $launch_status)" >&2
    exit "$launch_status"
  }
  local waited=0 seen_jvm=0 failure='timed out waiting for'
  while :; do
    if pgrep -f "liteoptimizer.bootbench=$label" >/dev/null; then
      seen_jvm=1
    elif [ -f "$MC/bench/boot-$label.txt" ] || [ "$seen_jvm" -eq 1 ] || fresh_client_crash; then
      failure='missing output for'
      break
    fi
    # A successful handoff alone tells us nothing about JVM completion. A crash
    # without a fresh report or observed PID cannot be distinguished from slow startup.
    [ "$waited" -lt 120 ] || break
    sleep 1
    waited=$((waited + 1))
  done
  # Ensure the java process has fully exited before the next run
  local drain=0
  while pgrep -f "liteoptimizer.bootbench=$label" >/dev/null && [ $drain -lt 20 ]; do
    sleep 1; drain=$((drain + 1))
  done
  sleep 2
  if [ ! -f "$MC/bench/boot-$label.txt" ]; then
    echo "[boot-bench] $failure '$label' — check $MC/logs/latest.log" >&2
    exit 3
  fi
  cp "$MC/bench/boot-$label.txt" "$OUT/boot-$label.txt"
  cat "$OUT/boot-$label.txt"
}

echo "[boot-bench] testing $(basename "$litemod") on MultiMC '$INSTANCE' via ai-desktop ($RUNS runs each, only='${ONLY:-all}')"
rm -f "$OUT"/boot-off-*.txt "$OUT"/boot-on-*.txt
for i in $(seq 1 "$RUNS"); do
  write_config off; run_one "off-$i"
  write_config on;  run_one "on-$i"
done

python3 - "$OUT" "$RUNS" <<'PY'
import re, statistics, sys
out, runs = sys.argv[1], int(sys.argv[2])
def load(prefix):
    rows = []
    for i in range(1, runs + 1):
        s = open(f"{out}/boot-{prefix}-{i}.txt").read().strip()
        d = {k: float(v) for k, v in re.findall(r'(\w+)=([-0-9.]+)', s)}
        rows.append(d)
    return rows
def median(rows, metric):
    values = [row[metric] for row in rows if row[metric] != -1]
    return statistics.median(values) if values else None

def display(value, unit):
    return f"{value:7.1f}{unit}" if value is not None else f"{'n/a':>7}"

off, on = load("off"), load("on")
print("\n=== Boot Benchmark Summary (median of %d runs) ===" % runs)
for metric, unit in [("wall_ms", "ms"), ("init_ms", "ms"), ("cpu_ms", "ms"), ("avg_cores", "cores"), ("cpu_pct", "%")]:
    a, b = median(off, metric), median(on, metric)
    delta = None if a is None or b is None else ((b - a) / a * 100.0 if a else 0.0)
    change = f"{delta:+6.1f}%" if delta is not None else f"{'n/a':>6}"
    print(f"  {metric:10s}: off={display(a, unit)}  on={display(b, unit)}  delta={change}")
PY
