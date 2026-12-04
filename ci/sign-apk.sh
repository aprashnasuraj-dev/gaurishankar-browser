#!/usr/bin/env bash
# Run only on a trusted release job with protected environment credentials.
set -euo pipefail
umask 077
root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
source "$root/ci/toolchain.env"
input=${1:?Usage: ci/sign-apk.sh artifact-directory output-directory}
output=${2:?Usage: ci/sign-apk.sh artifact-directory output-directory}
: "${ANDROID_KEYSTORE_B64:?Missing protected keystore}"
: "${ANDROID_KEY_ALIAS:?Missing protected key alias}"
: "${ANDROID_STORE_PASSWORD:?Missing protected store password}"
: "${ANDROID_KEY_PASSWORD:?Missing protected key password}"
: "${ANDROID_SIGNER_SHA256:?Missing expected signer fingerprint}"
: "${GITHUB_SHA:?Missing expected source commit}"
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
: "${sdk:?Missing Android SDK}"
bt="$sdk/build-tools/$ANDROID_BUILD_TOOLS"
[[ "$(cat "$input/source-commit.txt")" == "$GITHUB_SHA" ]] || { echo 'Build commit mismatch' >&2; exit 1; }
(cd "$input" && sha256sum --strict --check SHA256SUMS.txt)
if "$bt/apksigner" verify "$input/release-unsigned.apk" >/dev/null 2>&1; then echo 'Unexpected pre-signed APK' >&2; exit 1; fi
fingerprint=$(printf '%s' "$ANDROID_SIGNER_SHA256" | tr -d ':' | tr '[:upper:]' '[:lower:]')
[[ "$fingerprint" =~ ^[0-9a-f]{64}$ ]] || { echo 'Invalid expected certificate digest' >&2; exit 1; }
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
printf '%s' "$ANDROID_KEYSTORE_B64" | base64 --decode > "$work/upload.jks"
unset ANDROID_KEYSTORE_B64
"$bt/zipalign" -P 16 -f 4 "$input/release-unsigned.apk" "$work/aligned.apk"
"$bt/apksigner" sign --ks "$work/upload.jks" --ks-key-alias "$ANDROID_KEY_ALIAS" \
  --ks-pass env:ANDROID_STORE_PASSWORD --key-pass env:ANDROID_KEY_PASSWORD \
  --out "$work/release.apk" "$work/aligned.apk"
unset ANDROID_STORE_PASSWORD ANDROID_KEY_PASSWORD
"$bt/apksigner" verify --verbose --print-certs "$work/release.apk" > "$work/signature.txt"
mapfile -t signers < <(sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p' "$work/signature.txt")
[[ ${#signers[@]} -eq 1 && "${signers[0],,}" == "$fingerprint" ]] || { echo 'Signing identity mismatch' >&2; exit 1; }
"$bt/zipalign" -c -P 16 4 "$work/release.apk"
"$bt/aapt" dump badging "$work/release.apk" > "$work/badging.txt"
grep -q "^package: name='com.gaurishankar.browser'" "$work/badging.txt"
if grep -q '^application-debuggable' "$work/badging.txt"; then echo 'Release APK is debuggable' >&2; exit 1; fi
python3 "$root/ci/verify-native.py" "$work/release.apk" --report "$work/release-native.json"
mkdir -p "$output"
cp "$work/release.apk" "$work/signature.txt" "$work/badging.txt" "$work/release-native.json" "$input/source-commit.txt" "$output/"
(cd "$output" && sha256sum release.apk > SHA256SUMS.txt)
