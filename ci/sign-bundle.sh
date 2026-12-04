#!/usr/bin/env bash
# Separate Play upload key; never use the public historical sample key.
set -euo pipefail
umask 077
root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
input=${1:?Unsigned artifact directory required}
output=${2:?Signed output directory required}
: "${ANDROID_UPLOAD_KEYSTORE_B64:?Missing protected upload keystore}"
: "${ANDROID_UPLOAD_KEY_ALIAS:?Missing upload key alias}"
: "${ANDROID_UPLOAD_STORE_PASSWORD:?Missing upload store password}"
: "${ANDROID_UPLOAD_KEY_PASSWORD:?Missing upload key password}"
: "${ANDROID_UPLOAD_SIGNER_SHA256:?Missing pinned upload certificate digest}"
: "${GITHUB_SHA:?Missing expected commit}"
[[ "$(cat "$input/source-commit.txt")" == "$GITHUB_SHA" ]]
(cd "$input" && sha256sum --strict --check SHA256SUMS.txt)
fingerprint=$(printf '%s' "$ANDROID_UPLOAD_SIGNER_SHA256" | tr -d ':' | tr '[:upper:]' '[:lower:]')
[[ "$fingerprint" =~ ^[0-9a-f]{64}$ ]]
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
java "$root/ci/VerifyBundle.java" unsigned "$input/release-unsigned.aab"
printf '%s' "$ANDROID_UPLOAD_KEYSTORE_B64" | base64 --decode > "$work/upload.jks"
unset ANDROID_UPLOAD_KEYSTORE_B64
jarsigner -keystore "$work/upload.jks" -storepass:env ANDROID_UPLOAD_STORE_PASSWORD \
  -keypass:env ANDROID_UPLOAD_KEY_PASSWORD -digestalg SHA-256 \
  -signedjar "$work/release.aab" "$input/release-unsigned.aab" "$ANDROID_UPLOAD_KEY_ALIAS"
unset ANDROID_UPLOAD_STORE_PASSWORD ANDROID_UPLOAD_KEY_PASSWORD
java "$root/ci/VerifyBundle.java" "$input/release-unsigned.aab" "$work/release.aab" "$fingerprint" > "$work/bundle-signature.txt"
python3 "$root/ci/verify-native.py" "$work/release.aab" --report "$work/bundle-native.json"
[[ "$(cat "$output/source-commit.txt")" == "$GITHUB_SHA" && -f "$output/release.apk" ]]
cp "$work/release.aab" "$work/bundle-signature.txt" "$work/bundle-native.json" "$output/"
(cd "$output" && sha256sum release.apk release.aab > SHA256SUMS.txt)
