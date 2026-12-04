#!/usr/bin/env bash
# Dedicated, authorized ARM64 test device only. Never run on a personal phone.
set -euo pipefail
root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
source "$root/ci/toolchain.env"
apk=${1:?Usage: runtime-smoke.sh apk report-directory}
report=${2:?Missing report directory}
: "${ANDROID_SERIAL:?Explicit dedicated test device serial required}"
[[ ${DEDICATED_TEST_DEVICE:-} == yes ]] || { echo 'Dedicated test device required' >&2; exit 1; }
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
: "${sdk:?Missing Android SDK}"
bt="$sdk/build-tools/$ANDROID_BUILD_TOOLS"
adb="$sdk/platform-tools/adb"
mkdir -p "$(dirname -- "$report")"
mkdir -- "$report" # Refuse stale reports, including old PASS markers.
"$bt/apksigner" verify --verbose --print-certs "$apk" > "$report/signature.txt"
"$bt/aapt" dump badging "$apk" > "$report/badging.txt"
"$bt/zipalign" -c -P 16 4 "$apk" > "$report/zipalign.txt"
python3 "$root/ci/verify-native.py" "$apk" --report "$report/native.json"
pkg=$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" "$report/badging.txt")
activity=$(sed -n "s/^launchable-activity: name='\([^']*\)'.*/\1/p" "$report/badging.txt")
[[ "$pkg" =~ ^com\.gaurishankar\.browser(\.debug)?$ && "$activity" =~ ^[a-zA-Z0-9_.]+$ ]]
[[ "$pkg" == *.debug || ${ALLOW_RELEASE_RUNTIME:-} == yes ]] || { echo 'Release runtime requires explicit opt-in' >&2; exit 1; }
[[ $(timeout 30 "$adb" -s "$ANDROID_SERIAL" get-state) == device ]]
a() { timeout 120 "$adb" -s "$ANDROID_SERIAL" "$@"; }
abi=$(a shell getprop ro.product.cpu.abilist | tr -d '\r')
[[ ",$abi," == *,arm64-v8a,* ]] || { echo 'ARM64 device required' >&2; exit 1; }
page=$(a shell getconf PAGE_SIZE | tr -d '\r')
[[ "$page" == "${EXPECTED_PAGE_SIZE:-16384}" ]] || { echo "Unexpected device page size: $page" >&2; exit 1; }
api=$(a shell getprop ro.build.version.sdk | tr -d '\r')
[[ "$api" =~ ^[0-9]+$ && "$api" -ge 35 ]] || { echo 'API 35+ test device required' >&2; exit 1; }
printf 'abi=%s\npage_size=%s\napi=%s\n' "$abi" "$page" "$api" > "$report/device.txt"
sha256sum "$apk" > "$report/apk.sha256"
# Fresh install only: fail instead of silently replacing an existing app.
if a shell pm path "$pkg" | grep -q '^package:'; then echo 'Test device already contains app; use clean dedicated device' >&2; exit 1; fi
# On a dedicated device, crash buffer reset prevents stale crashes being counted.
a logcat -b crash -c
a install "$apk" | tee "$report/install.txt"
grep -qx 'Success' <(tr -d '\r' < "$report/install.txt")
a shell am start -W -n "$pkg/$activity" | tee "$report/launch.txt"
grep -q '^Status: ok' "$report/launch.txt"
sleep 15
a shell dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' > "$report/foreground.txt"
grep -Fq "$pkg/" "$report/foreground.txt"
a logcat -b crash -d -v brief > "$report/crash.txt"
if grep -Eq 'FATAL EXCEPTION|Fatal signal|AndroidRuntime' "$report/crash.txt"; then echo 'Crash buffer contains fatal event; investigate before release' >&2; exit 1; fi
printf 'PASS: installed, launched, foreground after 15 seconds; page size %s. Not a full functional test.\n' "$page" > "$report/result.txt"
cat "$report/result.txt"
