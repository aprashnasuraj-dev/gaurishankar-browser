#!/usr/bin/env bash
set -euo pipefail
root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
cd "$root"
source ci/toolchain.env
mode=${1:-debug}
cache_mode=${BUILD_CACHE_MODE:-normal}
case "$cache_mode" in normal|cold|warm-offline) ;; *) echo "Invalid BUILD_CACHE_MODE" >&2; exit 2;; esac
if [[ "$cache_mode" == cold ]]; then
  export GRADLE_USER_HOME=$(mktemp -d)
  export GRADLE_DOWNLOAD_CACHE=$(mktemp -d)
  trap 'rm -rf "$GRADLE_USER_HOME" "$GRADLE_DOWNLOAD_CACHE"' EXIT
fi
case "$mode" in debug|release) ;; *) echo 'Usage: ci/build-apk.sh [debug|release]' >&2; exit 2;; esac
python3 ci/preflight.py --root "$root"
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
: "${sdk:?ANDROID_SDK_ROOT or ANDROID_HOME is required}"
export ANDROID_HOME="$sdk" ANDROID_SDK_ROOT="$sdk"
java -version 2>&1 | grep -Eq "version \"${JDK_MAJOR}\." || { echo "JDK $JDK_MAJOR required" >&2; exit 1; }
[[ -f "$sdk/platforms/android-$ANDROID_PLATFORM/android.jar" ]] || { echo 'Android platform missing' >&2; exit 1; }
for tool in apksigner zipalign aapt; do [[ -x "$sdk/build-tools/$ANDROID_BUILD_TOOLS/$tool" ]] || exit 1; done
bt="$sdk/build-tools/$ANDROID_BUILD_TOOLS"
mkdir -p build-deliverables
rm -f build-deliverables/{debug.apk,release-unsigned.apk,release-unsigned.aab,SHA256SUMS.txt,debug-signature.txt,debug-badging.txt,source-commit.txt,debug-native.json,release-native.json,bundle-native.json}
args=(--no-daemon --console=plain --dependency-verification=strict --init-script ci/dependency-locks.init.gradle --no-build-cache clean :app:testDebugUnitTest :app:lintDebug :app:assembleDebug)
if [[ "$mode" == release ]]; then args+=(:app:lintRelease :app:assembleRelease :app:bundleRelease); fi
if [[ "$cache_mode" == warm-offline ]]; then
  export REQUIRE_CACHED_GRADLE=1
  args+=(--offline)
fi
bash ci/bootstrap-gradle.sh "${args[@]}"
# This baseline expects one APK per variant. Splits must be explicitly supported, never guessed.
shopt -s nullglob
debug=(app/build/outputs/apk/debug/*.apk)
[[ ${#debug[@]} -eq 1 ]] || { echo 'Expected exactly one debug APK' >&2; exit 1; }
"$bt/apksigner" verify --verbose --print-certs "${debug[0]}" > build-deliverables/debug-signature.txt
"$bt/zipalign" -c -P 16 4 "${debug[0]}"
"$bt/aapt" dump badging "${debug[0]}" > build-deliverables/debug-badging.txt
python3 ci/verify-native.py "${debug[0]}" --report build-deliverables/debug-native.json
cp -- "${debug[0]}" build-deliverables/debug.apk
if [[ "$mode" == release ]]; then
  release=(app/build/outputs/apk/release/*-unsigned.apk)
  bundle=(app/build/outputs/bundle/release/*.aab)
  [[ ${#release[@]} -eq 1 && ${#bundle[@]} -eq 1 ]] || { echo 'Expected one unsigned APK and one AAB' >&2; exit 1; }
  if "$bt/apksigner" verify "${release[0]}" >/dev/null 2>&1; then echo 'Unexpected pre-signed release APK' >&2; exit 1; fi
  python3 ci/verify-native.py "${release[0]}" --report build-deliverables/release-native.json
  python3 ci/verify-native.py "${bundle[0]}" --report build-deliverables/bundle-native.json
  cp -- "${release[0]}" build-deliverables/release-unsigned.apk
  cp -- "${bundle[0]}" build-deliverables/release-unsigned.aab
fi
git rev-parse HEAD > build-deliverables/source-commit.txt
(cd build-deliverables && files=(*.apk *.aab) && sha256sum -- "${files[@]}") > build-deliverables/SHA256SUMS.txt
