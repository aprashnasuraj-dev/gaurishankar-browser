# Gaurishankar Impossible v4.0.2 Protection RC3 — Protection Validation Report

## Identity

- Package: `com.gaurishankar.pantheon.debug`
- Version code: `16`
- Version name: `4.0.2-protection-rc3-debug`
- Minimum SDK: 26
- Target SDK: 35
- ABI: arm64-v8a
- APK bytes: 84295477
- APK SHA-256: `aa01974d93865a7781e27074e31fddaba9f15d30dc031b9f0fd87d891f3ffd30`

## Final acceptance statement

**Invariant 4 is satisfied. Final APK declares no hardware sensor, wake-lock, or audio permissions.**

The final merged APK declares exactly:

1. `android.permission.INTERNET`
2. `android.permission.ACCESS_NETWORK_STATE`

The following inherited entries are absent from the packaged manifest:

- `android.permission.HIGH_SAMPLING_RATE_SENSORS`
- `android.permission.WAKE_LOCK`
- `android.permission.MODIFY_AUDIO_SETTINGS`
- `${applicationId}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`

## Verification matrix

| Gate | Result |
|---|---:|
| Clean offline build | PASS |
| Gradle tasks | 40/40 executed |
| Static architecture audit | 51/51 PASS |
| JVM fixtures | 18/18 PASS |
| JavaScript probe | PASS, 14 events |
| Canvas stable in same journey | PASS |
| Canvas changes across journeys | PASS |
| Zero SystemClock.sleep | PASS |
| Zero SensorManager references | PASS |
| Zero truncate behavior | PASS |
| Zero cancel:true behavior | PASS |
| Final permissions | Exactly 2 |
| LoaderOptions in final DEX | CONFIRMED |
| SnakeYAML Engine Load in final DEX | CONFIRMED |
| java.beans in final DEX | 0 references |
| APK ZIP integrity | PASS |
| APK Signature Scheme v2 | PASS |
| 16 KB alignment | PASS |

## Shield mechanisms verified

- Shiva: deterministic journey-stable canvas privacy seed; stable inside a journey and rotated on journey change.
- EvidenceEpochManager: internal five-minute epoch rotation and epoch tagging without changing system time.
- Ganesha: fixed 50-sample robust timing window using median/MAD, with bounded EWMA context and no request modification.
- Krishna: bounded semantic/schema hashing on a temporary clone; original payload is not changed.
- Arjuna: fixed 100-entry buffer, loss-streak/burst detection, CUSUM and observed RTP evidence only.
- ShieldConfidence: aggregates module confidence; a score below 0.30 resets analysis state without touching GeckoRuntime, GeckoSession, networking, timers or UI input.

## Dependency proof

GeckoView's legacy SnakeYAML class calls are satisfied by an Android-safe compatibility adapter. Final DEX inspection confirms:

- `org.yaml.snakeyaml.LoaderOptions` is present.
- `org.snakeyaml.engine.v2.api.Load` is present.
- `java.beans` is absent.

## Protection boundary

The Shield is an observer. It does not cancel requests, rewrite responses, overwrite cache entries, inject network delay, alter RTP, block touches or shut down Gecko. Safe Mode disables analysis when a dependency fails while preserving browser operation.

## Device-validation boundary

No Android device or emulator was connected to the build environment. Compilation, fixtures and binary audits are proven. Live rendering, provider-specific extraction and long-duration device behavior remain physical-device validation items.
