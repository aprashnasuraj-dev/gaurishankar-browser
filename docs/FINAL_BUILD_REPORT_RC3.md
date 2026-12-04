# Gaurishankar Impossible v4.0.2 Protection RC3 — Final Build Report

## Build command

`./gradlew --offline --no-daemon --max-workers=1 clean :app:assembleDebug`

## Build result

- BUILD SUCCESSFUL in 1m 41s
- 40 actionable tasks: 40 executed
- JDK 17 / Gradle 8.13 / Kotlin 2.2.21
- Android Platform 36 / Build Tools 35.0.0
- Debug signing certificate

## Manifest correction

The host manifest uses unconditional `tools:node="remove"` rules to decline optional GeckoView permissions and AndroidX Core's private receiver permission. The final packaged manifest has exactly two uses-permission entries: INTERNET and ACCESS_NETWORK_STATE.

## APK

- File: `Gaurishankar_Impossible_v4.0.2_Protection_RC3-debug.apk`
- Bytes: 84295477
- SHA-256: `aa01974d93865a7781e27074e31fddaba9f15d30dc031b9f0fd87d891f3ffd30`
- Signature Scheme v2: verified
- 16 KB alignment: verified
- ZIP integrity: verified
- ABI: arm64-v8a

## Warnings

Two source deprecation warnings remain for Android WebView's `databaseEnabled` property. They do not fail compilation and are unrelated to GeckoView startup or the Shield.
