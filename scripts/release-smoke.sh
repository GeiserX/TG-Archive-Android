#!/usr/bin/env bash
# Smoke test of the minified release APK on a running emulator.
#   scripts/release-smoke.sh <apk> <https-url> [attempt]
#
# Unit and UI tests run the debug build. R8 only shrinks the release build, so
# a crash that only minified code has (issue #55 shipped that way) passes them.
# This installs the release APK, types an https address into Connect, taps
# Continue and expects the app to say the server is not an archive: proof the
# TLS connection ran and closed without the app dying.
#
# build/release-smoke/attempt-<n>/verdict says how it ended, for the retry in ci.yml.
# Each attempt writes its own directory, so a retry never mixes in the first one's evidence:
#   pass   the app connected and stayed up
#   infra  the emulator or adb failed before the app ran; worth one retry
#   fail   the app misbehaved; never retried
set -euo pipefail
apk=${1:?usage: $0 <apk> <https-url> [attempt]}
url=${2:?usage: $0 <apk> <https-url> [attempt]}
attempt=${3:-1}
[[ "$attempt" =~ ^[0-9]+$ ]] || { echo "release-smoke: attempt must be a number" >&2; exit 2; }
package=io.github.geiserx.tgarchive
out=build/release-smoke/attempt-$attempt
rm -rf "$out"
mkdir -p "$out"
verdict=infra
echo "$verdict" > "$out/verdict"

finish() {
  echo "$verdict" > "$out/verdict"
  if [ "$verdict" != pass ]; then
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb shell cat /sdcard/ui.xml > "$out/ui.xml" 2>/dev/null || true
    adb logcat -d > "$out/logcat.txt" 2>/dev/null || true
  fi
}
trap finish EXIT
fail() { echo "release-smoke: $1" >&2; verdict=fail; exit 1; }
trap 'echo "release-smoke: command failed at line $LINENO" >&2' ERR

dump() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb shell cat /sdcard/ui.xml; }
# The centre of the first node whose attributes match, as "x y".
centre() {
  grep -o "<node [^>]*$1[^>]*>" | sed -n 1p | grep -o 'bounds="[^"]*"' |
    sed -E 's/bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]"/\1 \2 \3 \4/' |
    awk '{ printf "%d %d", ($1 + $3) / 2, ($2 + $4) / 2 }'
}
tap() { # <attribute pattern> <ui dump>
  local x y
  read -r x y <<<"$(centre "$1" <<<"$2" || true)"
  [[ "${x:-}" =~ ^[0-9]+$ && "${y:-}" =~ ^[0-9]+$ ]] || fail "no bounds for $1"
  adb shell input tap "$x" "$y"
}
alive() { adb shell pidof "$package" >/dev/null 2>&1; }
wait_for() { # <attribute pattern> <seconds>
  local end=$((SECONDS + $2)) ui
  while ((SECONDS < end)); do
    alive || fail "the app is gone while waiting for $1"
    ui=$(dump || true)
    if grep -q "$1" <<<"$ui"; then printf '%s' "$ui"; return 0; fi
    sleep 1
  done
  fail "timed out waiting for $1"
}
keyboard_shown() { grep -q "mInputShown=true" <<<"$(adb shell dumpsys input_method 2>/dev/null || true)"; }

# Before the app runs, a failure is the emulator's: verdict stays infra.
adb wait-for-device
adb install -r "$apk" >/dev/null
adb logcat -c
adb shell am start -W -n "$package/.MainActivity" >/dev/null
verdict=fail

ui=$(wait_for 'class="android.widget.EditText"' 60)
tap 'class="android.widget.EditText"' "$ui"
sleep 1
# Quoted for the device's shell.
adb shell "input text '$url'"
# The address in the field proves it had focus and Continue is enabled.
wait_for "text=\"$url\"" 10 >/dev/null
# A soft keyboard can cover Continue: Back hides it, then wait until it is gone.
if keyboard_shown; then
  adb shell input keyevent 4
  for _ in 1 2 3 4 5; do keyboard_shown || break; sleep 1; done
fi
ui=$(wait_for 'text="Continue"' 10)
tap 'text="Continue"' "$ui"
wait_for 'does not look like an Archive-TG server' 60 >/dev/null
sleep 2
alive || fail "the app died after the connection closed"
if grep -q "Process: $package," <<<"$(adb logcat -d -b crash 2>/dev/null; adb logcat -d)"; then
  fail "the app logged a fatal exception"
fi
verdict=pass
echo "release-smoke: the minified release connected over https and stayed up"
