# Gaurishankar Impossible v4.0.1 Runtime Recovery RC2 — Build Report

## Identity

- Package: `com.gaurishankar.pantheon.debug`
- Version code: `15`
- Version name: `4.0.1-runtime-recovery-rc2-debug`
- Compile SDK: 36
- Target SDK: 35
- Minimum SDK: 26
- ABI: `arm64-v8a`
- Signing: Android debug certificate, APK Signature Scheme v2

## Physical-device failure addressed

The RC1 physical-device report showed the splash and then immediate process exit. Without logcat, the exact exception or native signal is not provable. The source audit identified a concrete startup hazard: RC1 inflated `GeckoView` inside `setContentView()`, so Gecko class/native initialization could fail before the native browser shell existed and before a defensive boundary could run.

## Runtime recovery changes

1. The browser XML now contains a native empty `FrameLayout`; no `GeckoView` is inflated from XML.
2. `GeckoView`, `GeckoRuntime`, and `GeckoSession` are created programmatically after the shell renders, inside a full `Throwable` boundary.
3. `BrowserActivity` runs in the isolated `:browser` app process. `SplashActivity` remains in the main process until the browser sends a readiness signal.
4. If the Gecko process dies from a native signal, the main splash process resumes with Retry, Basic Browser, and Diagnostics controls instead of the app disappearing.
5. Ordinary Gecko initialization failures fall back to a platform Android WebView and mark the Shield BYPASSED/Safe Mode.
6. Native libraries use legacy/extracted packaging (`extractNativeLibs=true`) to avoid direct-APK native mapping compatibility failures.
7. The global uncaught-exception handler records the exception and delegates to Android's prior handler. It does not automatically restart and therefore cannot create a crash loop.
8. Startup stages are persisted before Gecko operations, allowing a native crash to be localized to the last completed stage on the next launch.
9. All four Shield controllers are constructed on a dedicated non-UI bootstrap thread.
10. Built-in WebExtension registration begins asynchronously after the first Gecko page starts and never blocks `loadUri()`.
11. The first new root session requests `about:blank` before extension readiness is required.

## Four-Core deepening

- Shiva: remains extension-based; extension/probe failure bypasses Shiva safely. No nonexistent GeckoView `evaluateJavascript` API was introduced.
- Ganesha: non-finite model state is reset; variance is finite and non-negative before square root and anomaly threshold evaluation.
- Krishna: `spin`, `bet`, `round`, `win`, and `fg5/req` tokens in path or query classify the resource as dynamic before config matching.
- Arjuna: circular-buffer input accepts nullable values and silently rejects null, NaN, non-finite, zero/negative bet, and negative win values.

## Clean build evidence

- Build mode: offline, no Gradle build cache, no persistent Gradle daemon, one worker.
- Static architecture audit: 51/51 passed.
- JVM fixtures: 12/12 passed, 0 failures, 0 errors.
- JavaScript page-world probe smoke: passed, 10 events.
- Kotlin/Java source compilation: passed.
- Android resource and manifest processing: passed.
- DEX and duplicate-class checks: passed.
- Gecko native packaging: passed, 11 arm64-v8a libraries.
- WebExtension assets: 4 present.
- Forbidden legacy app class hits: 0.
- APK ZIP integrity: passed.
- APK Signature Scheme v2: passed.
- `zipalign -P 16` verification: passed.

## Crash diagnostics

Java/Kotlin and handled initialization failures are written to:

- `/data/user/0/com.gaurishankar.pantheon.debug/files/crash_<timestamp>.log`
- Equivalent common alias: `/data/data/com.gaurishankar.pantheon.debug/files/crash_<timestamp>.log`

Additional files:

- `files/startup_trace.log`
- `files/startup_state.txt`
- `files/latest_crash_path.txt`

The recovery UI can display and copy these diagnostics without root or ADB.
