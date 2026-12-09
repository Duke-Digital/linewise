#!/usr/bin/env bash
# Captures OCR word boxes for a fixture on a real device.
#
#   tools/capture/capture.sh <fixture-key> <pdf> [adb serial]
#   e.g. tools/capture/capture.sh frog-and-toad "$LINEWISE_FIXTURES/scripts/frog_and_toad.pdf" 192.168.1.20:5555
#
# Needs a debug build installed and the device unlocked (the capture screen keeps it awake once started).
# It closes the app when done (test devices are left without it running).
# Writes $LINEWISE_FIXTURES/words/<key>.json and <key>.meta.json. Never touches the app's library.
set -euo pipefail

key=${1:?fixture key}; pdf=${2:?pdf path}; serial=${3:-}
fixtures=${LINEWISE_FIXTURES:?Set LINEWISE_FIXTURES to the test-script folder}
adb=${ADB:-adb}
[[ -n $serial ]] && adb="$adb -s $serial"
pkg=tech.dukedigital.linewise.debug
dir=/sdcard/Android/data/$pkg/files/capture

$adb shell mkdir -p "$dir/in" "$dir/out"
$adb shell "rm -f '$dir'/in/*.pdf '$dir/out/$key'.*"
$adb push "$pdf" "$dir/in/$key.pdf" >/dev/null
$adb shell am start -S -n "$pkg/tech.dukedigital.linewise.CaptureActivity" >/dev/null
echo "Capturing $key on the device…"

start=$(date +%s)
until $adb shell "test -f '$dir/out/$key.done'" 2>/dev/null; do
  sleep 5
  (( $(date +%s) - start > 3600 )) && { echo "Timed out after an hour" >&2; exit 1; }
done

status=$($adb shell cat "$dir/out/$key.done")
if [[ $status != ok ]]; then echo "Capture failed: $status" >&2; exit 1; fi

mkdir -p "$fixtures/words"
$adb pull "$dir/out/$key.json" "$fixtures/words/$key.json" >/dev/null
$adb pull "$dir/out/$key.meta.json" "$fixtures/words/$key.meta.json" >/dev/null
$adb shell "rm -f '$dir'/in/*.pdf"
$adb shell am force-stop "$pkg"
echo "Saved $fixtures/words/$key.json"
cat "$fixtures/words/$key.meta.json"; echo
