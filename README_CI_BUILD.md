# Gaurishankar Pantheon v5.0.0 — Thin CI Build

This kit contains the complete verified ProofShield source and the local GeckoView AAR. It does **not** contain a 700+ MB Android toolchain. A GitHub Actions runner installs only the exact components required for the build, then runs the normal Gradle/AGP/AAPT2 pipeline.

## One-time signing setup

Run locally on a machine with Java `keytool`:

```bash
./ci/create_release_keystore.sh pantheon-release.jks pantheon
```

Create these encrypted GitHub Actions secrets from the script output:

- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

Never commit or upload the `.jks` file to the repository.

## Build

1. Create a private GitHub repository.
2. Push the contents of this directory to the repository.
3. Add the four encrypted secrets.
4. Open **Actions → Build ProofShield Final → Run workflow**.
5. Download the `Gaurishankar-Pantheon-v5.0.0-ProofShield-Final` artifact.

The workflow installs JDK 17, Gradle 8.13, Platform 36, Build Tools 35.0.0 and platform-tools; runs all source audits, unit tests and `assembleRelease`; zipaligns before signing; signs with APK v2/v3; then verifies signature, alignment, DEX, APK size and the 11 arm64 libraries.

## Local build alternative

With JDK 17, Gradle 8.13 and an Android SDK installed:

```bash
export ANDROID_SDK_ROOT=/path/to/android-sdk
export ANDROID_KEYSTORE_PATH=/private/path/pantheon-release.jks
export ANDROID_KEYSTORE_PASSWORD='...'
export ANDROID_KEY_ALIAS='pantheon'
export ANDROID_KEY_PASSWORD='...'
./ci/build_release.sh
```

## Release identity

- Package: `com.gaurishankar.pantheon`
- Version: `5.0.0-proofshield-final`
- Version code: `25`
- Min SDK: `26`
- Target SDK: `35`
- Compile SDK: `36`
- ABI: `arm64-v8a`
