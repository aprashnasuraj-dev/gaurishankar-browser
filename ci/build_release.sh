#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"
: "${ANDROID_SDK_ROOT:=${ANDROID_HOME:-}}"
export ANDROID_HOME="$ANDROID_SDK_ROOT"
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$HOME/.gradle}"
mkdir -p release-output
./ci/audit_source.sh | tee release-output/source-audit.log
gradle --no-daemon --max-workers=1 clean test assembleRelease | tee release-output/gradle-build.log
UNSIGNED=$(find app/build/outputs/apk/release -name '*release-unsigned.apk' -o -name '*release.apk' | head -1)
test -f "$UNSIGNED"
BT="$ANDROID_SDK_ROOT/build-tools/35.0.0"
ALIGNED=release-output/Gaurishankar_Pantheon_v5.0.0_ProofShield_Final-aligned-unsigned.apk
FINAL=release-output/Gaurishankar_Pantheon_v5.0.0_ProofShield_Final.apk
"$BT/zipalign" -P 16 -f -v 4 "$UNSIGNED" "$ALIGNED"
: "${ANDROID_KEYSTORE_PATH:?Set ANDROID_KEYSTORE_PATH}"
: "${ANDROID_KEYSTORE_PASSWORD:?Set ANDROID_KEYSTORE_PASSWORD}"
: "${ANDROID_KEY_ALIAS:?Set ANDROID_KEY_ALIAS}"
: "${ANDROID_KEY_PASSWORD:?Set ANDROID_KEY_PASSWORD}"
"$BT/apksigner" sign \
  --ks "$ANDROID_KEYSTORE_PATH" \
  --ks-pass "pass:$ANDROID_KEYSTORE_PASSWORD" \
  --ks-key-alias "$ANDROID_KEY_ALIAS" \
  --key-pass "pass:$ANDROID_KEY_PASSWORD" \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out "$FINAL" "$ALIGNED"
./ci/audit_apk.sh "$FINAL" | tee release-output/apk-audit.log
