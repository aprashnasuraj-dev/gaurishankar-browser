# Gaurishankar V6 HUD engineering release

Version: 6.0.0 (versionCode 60)

## Release scope

V6 restores the Pantheon HUD as a functional control surface while retaining the conservative ProofShield evidence model. The engineering release is debug-signed ARM64 and is not a production-signed Play Store build.

### Implemented HUD controls

- **Live Capture** — explicit user gate for Shield evidence ingestion. When OFF, page analysis events are acknowledged and discarded before evidence ingress while navigation and engine-control events remain available for browser health and recovery. This does not uninstall browser capture hooks.
- **Bonus Triggers** — opt-in observational feature. It is fed only by already-classified Echo outcome evidence and reconstructed complete-round evidence. A false→true transition increments the trigger counter and creates an informational notification. It never clicks, wagers, changes a game, or predicts the next result.
- **Provider** — read-only provider/adapter state including identity, host, confidence, mapped fields, schema paths, validation gates, and financial-analysis suspension.
- **START MBTE** — deterministic local Model-Based Transition Test Engine for HUD state hardening. It exercises thousands of bonus and queue transitions. It is not a betting engine and does not interact with a website.
- **Studio** — read-only local evidence snapshot workspace.
- **Diagnostics** — existing structured diagnostics and self-test surface, launched directly from the HUD.
- **Minimize / Close / Reopen** — minimize to bubble, dismiss the panel without changing capture consent, and reopen through the existing Show Pantheon HUD menu action.

## Bonus Trigger evidence contract

A trigger is an observation, not a prediction. V6 currently recognizes bonus-positive state from the existing classifier paths:

1. Echo outcome evidence classified by the existing bounded bonusHint logic.
2. Complete reconstructed financial rounds whose mode/provenance identifies bonus/free-spin semantics.

Repeated positive observations while already active are deduplicated. A later non-bonus observation clears the active edge; the next positive edge can trigger again. Page reset clears active state while preserving the page-session count; journey reset clears the count.

## Reliability hardening

- Priority-aware bounded notification queue.
- Stale notification timer invalidation.
- Main-thread notifier ownership.
- Notification overflow accounting visible in HUD metrics.
- Explicit CaptureStatus.DISABLED state.
- V6 source contract covering visible controls and their handlers.
- Unit tests for queue behavior, bonus state, and MBTE state transitions.
- Existing dual source-qualification jobs, strict Gradle dependency verification, APK checksum verification, and native APK validation remain mandatory.

## Qualification boundary

A green V6 workflow establishes source qualification and packaging integrity for the exact debug APK produced by that workflow. It does **not** establish physical-device behavior. Before calling V6 production-qualified, separately verify on representative Android devices:

- Prime and Echo startup/fallback.
- HUD touch/drag/minimize/close/reopen at 320–600dp, landscape, split-screen, and large font.
- Live Capture OFF/ON across page navigation.
- Bonus Triggers using an owned or explicitly authorized deterministic fixture.
- Provider/Studio/Diagnostics return paths.
- MBTE completion and cancellation/lifecycle behavior.
- rotation/background/renderer-loss recovery.
- memory/CPU/frame timing and a sustained soak.

No automated wagering, third-party access-control bypass, or claim of future-result prediction is part of V6.
