#!/usr/bin/env bash
set -euo pipefail
OUT=${1:-pantheon-release.jks}
ALIAS=${2:-pantheon}
read -rsp 'Keystore password: ' KSP; echo
read -rsp 'Key password: ' KP; echo
keytool -genkeypair -v -keystore "$OUT" -storepass "$KSP" -keypass "$KP" \
  -alias "$ALIAS" -keyalg RSA -keysize 4096 -validity 9125 \
  -dname 'CN=Gaurishankar Pantheon, OU=ProofShield, O=Gaurishankar, C=NP'
printf '\nGitHub secrets to set:\n'
printf 'ANDROID_KEYSTORE_BASE64='; base64 -w0 "$OUT"; echo
printf 'ANDROID_KEYSTORE_PASSWORD=%s\n' "$KSP"
printf 'ANDROID_KEY_ALIAS=%s\n' "$ALIAS"
printf 'ANDROID_KEY_PASSWORD=%s\n' "$KP"
echo 'Keep the keystore private. It is not included in the source kit.'
