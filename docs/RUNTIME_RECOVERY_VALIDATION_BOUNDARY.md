# Runtime Recovery RC2 — Validation Boundary

## Verified locally

- Full clean offline compilation and APK assembly.
- 12 deterministic JVM tests.
- JavaScript probe behavior.
- 51 static architectural requirements.
- Manifest, DEX, extension assets, ABI, native libraries, ZIP integrity, signing, and alignment.
- Source requests `about:blank` on the first new root Gecko session before WebExtension readiness.
- Java/Kotlin Gecko initialization failures route to basic Android WebView fallback.
- Gecko Activity is isolated in `:browser`; the main splash process remains available for native-process recovery.

## Not physically verified here

No Android device or emulator is connected. Therefore this environment cannot honestly confirm:

- that the specific phone renders Gecko `about:blank`;
- whether the original RC1 failure was Java, `UnsatisfiedLinkError`, or a native signal;
- vendor ROM/WebView compatibility;
- live provider login, iframe, popup, native messaging, or payload extraction;
- long-duration memory and renderer stability.

The RC2 design changes the failure behavior: a catchable Gecko failure opens basic WebView fallback; a native Gecko-process death should return to the still-running recovery splash rather than close the complete application. Physical installation remains the decisive acceptance test.
