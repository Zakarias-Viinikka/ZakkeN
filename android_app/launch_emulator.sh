#!/usr/bin/env bash
# Boot the e2e x86_64 emulator (emulator-5554) and wait until it is ready to
# install on. Never touches the physical phone. Idempotent: if the emulator
# is already booted, only the resize/density check runs.
#
# The boot command is copied verbatim from docs/emulator_setup_guide.md (see
# also docs/TESTING_ON_PC.md and nov30_handoff_current.md). Change it here,
# not at those copies.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

EMU="emulator-5554"
AVD="e2e_x86"
EMULATOR_BIN="/home/zakke/Android/Sdk/emulator/emulator"
LOG_FILE="$HOME/.android/e2e_x86.log"

fail() { echo "[launch_emulator] $*" >&2; exit 1; }
log()  { echo "[launch_emulator] $*" >&2; }

command -v adb >/dev/null 2>&1 || fail "adb not on PATH"
[ -x "$EMULATOR_BIN" ] || fail "emulator binary not found at $EMULATOR_BIN"
mkdir -p "$(dirname "$LOG_FILE")"

# Capture first, grep second (avoids SIGPIPE false failures under pipefail).
DEVICES="$(adb devices 2>/dev/null || true)"
if ! printf '%s\n' "$DEVICES" | awk -v e="$EMU" 'NR>1 && $1==e && $2=="device" {f=1} END{exit !f}'; then
  log "$EMU is not running. Booting $AVD (log: $LOG_FILE)"
  (
    "$EMULATOR_BIN" -avd "$AVD" -port 5554 -no-snapshot -gpu host \
      > "$LOG_FILE" 2>&1 </dev/null &
  )
  adb -s "$EMU" wait-for-device
else
  log "$EMU is already online"
fi

log "waiting for boot to finish"
until [ "$(adb -s "$EMU" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" = "1" ]; do
  sleep 2
done

ABI="$(adb -s "$EMU" shell getprop ro.product.cpu.abi 2>/dev/null | tr -d '\r' || true)"
[ "$ABI" = "x86_64" ] || fail "$EMU reports ABI '$ABI', expected x86_64"

adb -s "$EMU" shell wm size 720x1600
adb -s "$EMU" shell wm density 280
log "Emulator ready: GPU host, 720x1600, density 280"
