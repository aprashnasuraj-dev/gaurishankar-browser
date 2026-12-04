# Final build report

## Result

Engineering status: **LOCAL BUILD PASS / DEVICE VALIDATION PENDING**

## Final artifact identity

- Application label: Gaurishankar Four-Core
- Package: `com.gaurishankar.pantheon.debug`
- Version code: 14
- Version name: `4.0.0-fourcore-rc1-debug`
- Compile SDK: 36
- Target SDK: 35
- Minimum SDK: 26
- ABI: arm64-v8a
- APK bytes: 173,244,178
- APK SHA-256: `1096a183165de3a47224e376b95dbf5584f046c8f5d7e3b1c35e0143deaad933`

## Verification

- Clean source-to-APK build: PASS
- JVM fixtures: 10/10 PASS
- Page-probe smoke: PASS (`events=10`)
- Static architecture audit: 51/51 PASS
- Duplicate-class check: PASS
- APK ZIP integrity: PASS
- APK signature scheme v2: PASS
- 16 KB native alignment: PASS
- Extension assets: 4/4 present
- Native libraries: 11, arm64-v8a only
- Forbidden legacy class hits: 0
- Connected devices: 0

## Important interpretation limits

Ganesha detects timing outliers; it does not prove server-side rerolling. Krishna detects bounded-prefix configuration changes; it does not prove malicious intent. Arjuna reports observed session return from captured valid samples; it is not theoretical RTP and does not prove rigging. Shiva presents a coarse page-visible persona but cannot guarantee compatibility with every anti-fraud implementation.
