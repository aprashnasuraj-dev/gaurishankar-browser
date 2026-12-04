# Gaurishankar Impossible v4.0.2 Protection RC3

This is the reduced GeckoView browser with the Four-Core observer Shield:

- Shiva journey-stable fingerprint privacy
- Ganesha robust latency analysis
- Krishna bounded semantic/schema integrity
- Arjuna observed RTP, CUSUM and burst analysis
- Evidence epochs, ShieldConfidence, independent circuit breakers and 1 Hz HUD
- Runtime recovery shell and Android WebView fallback

## Identity

- Namespace/application base: `com.gaurishankar.pantheon`
- Debug package: `com.gaurishankar.pantheon.debug`
- Version code: `16`
- Version name: `4.0.2-protection-rc3-debug`
- Minimum SDK: 26
- Target SDK: 35
- Compile SDK: 36
- ABI: arm64-v8a

## Permission invariant

The final APK declares exactly:

- `android.permission.INTERNET`
- `android.permission.ACCESS_NETWORK_STATE`

Optional GeckoView sensor, wake-lock and audio permissions are explicitly removed by the host manifest.

## Offline build

Extract the recovered Stage 1 toolchain and set its location when it is not under the default `/mnt/data` path:

```bash
export GAURISHANKAR_TOOLCHAIN_ROOT=/path/to/Gaurishankar_Offline_Android_Toolchain_Linux_x64
./gradlew --offline --no-daemon --max-workers=1 clean :app:assembleDebug
```

Run tests and audits:

```bash
./gradlew --offline --no-daemon --max-workers=1 :app:testDebugUnitTest
python3 scripts/verify_fourcore_static.py
node scripts/probe-smoke.mjs
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
