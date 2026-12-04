#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
OUT_DIR="$ROOT/final-delivery"
FINAL_NAME="Gaurishankar_Pantheon_v5.1.0_ProofShield_Rebuild.apk"

: "${ANDROID_SDK_ROOT:?ANDROID_SDK_ROOT must point to Android SDK Platform 35 / Build Tools 35}"
: "${GAURISHANKAR_OFFLINE_MAVEN:?GAURISHANKAR_OFFLINE_MAVEN must point to the pinned offline Maven repository}"
: "${PANTHEON_RELEASE_KEYSTORE:?PANTHEON_RELEASE_KEYSTORE is required}"
: "${PANTHEON_RELEASE_KEY_ALIAS:?PANTHEON_RELEASE_KEY_ALIAS is required}"
: "${PANTHEON_RELEASE_STORE_PASSWORD:?PANTHEON_RELEASE_STORE_PASSWORD is required}"
: "${PANTHEON_RELEASE_KEY_PASSWORD:?PANTHEON_RELEASE_KEY_PASSWORD is required}"

BUILD_TOOLS="$ANDROID_SDK_ROOT/build-tools/35.0.0"
ZIPALIGN="$BUILD_TOOLS/zipalign"
APKSIGNER="$BUILD_TOOLS/apksigner"
for tool in "$ZIPALIGN" "$APKSIGNER"; do
  [[ -x "$tool" ]] || { echo "Missing required tool: $tool" >&2; exit 20; }
done
[[ -f "$ANDROID_SDK_ROOT/platforms/android-35/android.jar" ]] || { echo "Missing Android Platform 35" >&2; exit 21; }
[[ -f "$PANTHEON_RELEASE_KEYSTORE" ]] || { echo "Missing release keystore" >&2; exit 22; }

free_kb=$(df -Pk "$ROOT" | awk 'NR==2 {print $4}')
(( free_kb >= 2 * 1024 * 1024 )) || { echo "At least 2 GiB free disk is required" >&2; exit 23; }

cd "$ROOT"
./gradlew --offline --no-daemon --max-workers=1 clean testReleaseUnitTest assembleRelease

UNSIGNED=$(find "$ROOT/app/build/outputs/apk/release" -maxdepth 1 -type f -name '*-unsigned.apk' -print -quit)
[[ -n "$UNSIGNED" && -f "$UNSIGNED" ]] || { echo "Unsigned release APK not found" >&2; exit 24; }

mkdir -p "$OUT_DIR"
ALIGNED="$OUT_DIR/Gaurishankar_Pantheon_v5.1.0_ProofShield_Rebuild-aligned-unsigned.apk"
FINAL="$OUT_DIR/$FINAL_NAME"
rm -f "$ALIGNED" "$FINAL"

"$ZIPALIGN" -P 16 -f -v 4 "$UNSIGNED" "$ALIGNED"
"$ZIPALIGN" -c -P 16 -v 4 "$ALIGNED"

"$APKSIGNER" sign \
  --ks "$PANTHEON_RELEASE_KEYSTORE" \
  --ks-key-alias "$PANTHEON_RELEASE_KEY_ALIAS" \
  --ks-pass "pass:$PANTHEON_RELEASE_STORE_PASSWORD" \
  --key-pass "pass:$PANTHEON_RELEASE_KEY_PASSWORD" \
  --v1-signing-enabled false \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --v4-signing-enabled false \
  --out "$FINAL" \
  "$ALIGNED"

# Immutable after signing: audit only; no ZIP writes after this point.
"$ROOT/scripts/release/audit-apk.sh" "$FINAL" 26 5.1.0-proofshield-rebuild
sha256sum "$FINAL" | tee "$OUT_DIR/${FINAL_NAME%.apk}_SHA256SUMS.txt"
rm -f "$ALIGNED"
printf 'FINAL_APK=%s\n' "$FINAL"
