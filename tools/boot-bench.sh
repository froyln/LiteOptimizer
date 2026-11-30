#!/usr/bin/env bash
# Benchmark Minecraft 1.12.2 + LiteLoader boot time and CPU usage (boot pillar OFF vs ON)
# inside the isolated headless Sway desktop (~/Dev/ai-desktop.sh) via MultiMC.
#
# Launches the MultiMC instance (default: "1.12.2") N times per mode, exits on the first
# GuiMainMenu frame, and prints wall-clock time, Minecraft.init() time, total CPU time, and
# average core utilization. Restores instance.cfg, liteoptimizer.json, and mods on exit.
#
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
if ! "$AI_DESKTOP" status >/dev/null 2>&1; then
  "$AI_DESKTOP" start >/dev/null
fi

INSTANCE_DIR="$HOME/.local/share/multimc/instances/$INSTANCE"
MC="$INSTANCE_DIR/minecraft"
CFG="$INSTANCE_DIR/instance.cfg"
OPT="$MC/liteconfig/common/liteoptimizer.json"
MODS_DIR="$MC/mods/1.12.2"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$ROOT/run/bootbench"; mkdir -p "$OUT"

[ -d "$MODS_DIR" ] || { echo "MultiMC instance mods dir not found: $MODS_DIR" >&2; exit 1; }
litemod="$(ls -t "$ROOT"/build/libs/liteoptimizer-liteloader-*.litemod 2>/dev/null | head -n1)"
[ -n "$litemod" ] || { echo "No litemod in build/libs/ - run ./gradlew build --offline first." >&2; exit 1; }

# Back up instance config, liteoptimizer.json, and existing LiteOptimizer litemod(s)
cp "$CFG" "$CFG.bootbench-backup"
[ -f "$OPT" ] && cp "$OPT" "$OPT.bootbench-backup" || true
OLD_MODS_BAK="$(mktemp -d)"
shopt -s nullglob nocaseglob
for f in "$MODS_DIR"/liteoptimizer*.litemod; do
  [ -f "$f" ] && mv "$f" "$OLD_MODS_BAK/"
done
shopt -u nullglob nocaseglob
cp "$litemod" "$MODS_DIR/"

cleanup() {
  mv -f "$CFG.bootbench-backup" "$CFG"
  [ -f "$OPT.bootbench-backup" ] && mv -f "$OPT.bootbench-backup" "$OPT" || true
  shopt -s nullglob nocaseglob
  rm -f "$MODS_DIR"/liteoptimizer*.litemod
  for f in "$OLD_MODS_BAK"/*.litemod; do
    [ -f "$f" ] && mv "$f" "$MODS_DIR/"
  done
  shopt -u nullglob nocaseglob
  rmdir "$OLD_MODS_BAK" 2>/dev/null || true
}
trap cleanup EXIT

write_config() {  # $1 = off|on
  python3 - "$1" "$ONLY" "$ALL_OFF_BASE" "$OPT" "$ROOT/src/main/java/dev/froyln/liteoptimizer/config/Option.java" <<'PY'
import json, os, re, sys
mode, only, all_off, path, options = sys.argv[1], sys.argv[2], sys.argv[3] == "1", sys.argv[4], sys.argv[5]
text = open(options).read()
keys = re.findall(r'^\s*[A-Z_0-9]+\("([a-z_0-9]+)",\s*(null|[A-Z_]+),', text, re.M)
cfg = {}
for k, pillar in keys:
    is_boot = (k == "boot" or pillar == "BOOT")
    if mode == "off":
        cfg[k] = False if (all_off or is_boot) else True
    else:
        if only:
            if k == "boot":
                cfg[k] = True
            elif pillar == "BOOT":
                cfg[k] = (k == only)
            else:
                cfg[k] = not all_off
        else:
            cfg[k] = True if is_boot else (not all_off)
os.makedirs(os.path.dirname(path), exist_ok=True)
json.dump(cfg, open(path, "w"), indent=2)
PY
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
  "$AI_DESKTOP" exec multimc -l "$INSTANCE" -o -n BootBenchTester >/dev/null 2>&1
  local waited=0 started=0
  while [ $waited -lt 120 ]; do
    if pgrep -f "liteoptimizer.bootbench=$label" >/dev/null; then
      started=1
    elif [ $started -eq 1 ] && [ -f "$MC/bench/boot-$label.txt" ]; then
      break
    elif [ $started -eq 1 ] && [ $waited -gt 10 ]; then
      # game exited without writing output (crash)
      break
    fi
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
    echo "[boot-bench] missing output for '$label' — check $MC/logs/latest.log" >&2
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
off, on = load("off"), load("on")
print("\n=== Boot Benchmark Summary (median of %d runs) ===" % runs)
for metric, unit in [("wall_ms", "ms"), ("init_ms", "ms"), ("cpu_ms", "ms"), ("avg_cores", "cores"), ("cpu_pct", "%")]:
    a = statistics.median(r[metric] for r in off)
    b = statistics.median(r[metric] for r in on)
    delta = ((b - a) / a * 100.0) if a else 0.0
    print(f"  {metric:10s}: off={a:7.1f}{unit}  on={b:7.1f}{unit}  delta={delta:+6.1f}%")
PY
