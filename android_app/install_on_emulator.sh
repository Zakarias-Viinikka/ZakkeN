#!/usr/bin/env bash
# Build and install the debug app on the e2e emulator ONLY (emulator-5554).
# Never targets the physical phone. Usage: ./install_on_emulator.sh [--launch]
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

EMU="emulator-5554"
APP_PACKAGE="z.zndroid"

fail() { echo "[install_on_emulator] $*" >&2; exit 1; }
log()  { echo "[install_on_emulator] $*" >&2; }

command -v adb >/dev/null 2>&1 || fail "adb not on PATH"

# Capture first, grep second (avoids SIGPIPE false failures under pipefail).
DEVICES="$(adb devices 2>/dev/null || true)"
if ! printf '%s\n' "$DEVICES" | awk -v e="$EMU" 'NR>1 && $1==e && $2=="device" {f=1} END{exit !f}'; then
  echo "$DEVICES" >&2
  fail "$EMU is not online. Boot it with the command in nov30_handoff_current.md"
fi

BOOTED="$(adb -s "$EMU" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
[ "$BOOTED" = "1" ] || fail "$EMU has not finished booting (sys.boot_completed='$BOOTED')"

ABI="$(adb -s "$EMU" shell getprop ro.product.cpu.abi 2>/dev/null | tr -d '\r' || true)"
[ "$ABI" = "x86_64" ] || fail "$EMU reports ABI '$ABI', expected x86_64"

log "target: $EMU ($ABI)"
ANDROID_SERIAL="$EMU" ./build_and_install.sh

if [ "${1:-}" = "--launch" ]; then
  log "launching $APP_PACKAGE on $EMU"
  adb -s "$EMU" shell am start -n "$APP_PACKAGE/.MainActivity"
fi
