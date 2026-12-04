# ProofShield v5.1 — Phase 1 Project Audit

**Audit date:** 2026-07-24  
**Working tree:** `/home/workdir/Pantheon_ProofShield_v5.1.0_Rebuild`  
**Baseline preserved:** `/home/workdir/pantheon_ci_kit_baseline_v5.0.0` (not modified)

## 1. Executive finding

The source tree is a functioning partial v5.1 rebuild rather than an untouched v5.0 project. Several RCA remediations already exist: priority-aware ingress, Prime startup-stage diagnostics, dynamic navigation coverage messaging, encrypted critical-evidence journaling, signed proof coverage manifests, a revision-checked system snapshot, and a persistent movable HUD.

The architecture is not yet ready for provider-agnostic adaptive operation. The largest remaining foundation problem is that browser observations still enter the system as a stringly typed `ShieldEvent`; one 876-line `ShieldCoordinator` then performs parsing, routing, decoding, round assembly, statistical analysis, proof submission, user protection, state mutation, and HUD-facing projection. Two overlapping state systems (`ShieldStateStore` and `shield.Parvati`) remain live. This makes evidence semantics difficult to prove and allows drift between detector state and user-visible state.

## 2. Verified build and platform constraints

| Item | Verified value | Engineering implication |
|---|---|---|
| Gradle project | Single `:app` module | All security, capture, proof, UI, and browser code is coupled at module level |
| Namespace/application ID | `com.gaurishankar.pantheon` | Stable package identity |
| minSdk | 26 | Android 8.0 minimum |
| targetSdk | 35 | Current behavior targets Android 15 APIs |
| compileSdk | 36 in Gradle; manual build uses API 35 | Build definitions are inconsistent and must be unified |
| Java/Kotlin target | JVM 17 | Compatible with current manual compiler route |
| ABI | `arm64-v8a` only | APK will not install on x86/x86_64 or 32-bit ARM devices |
| Browser runtime | Local GeckoView AAR plus Echo WebView fallback | Prime is large; D8/package time is dominated by Gecko payload |
| Permissions | INTERNET and ACCESS_NETWORK_STATE | Narrow permission surface |
| Process model | `BrowserActivity` in `:browser` process | Process death/recovery and cross-process state durability are mandatory |
| Release shrinking | Disabled | 167 MB-class APK and slow dex/package pipeline |

### Baseline build result

1. `./gradlew --offline clean assembleDebug` did not start because `gradlew` hardcodes an obsolete `/mnt/data/Gaurishankar_Offline_Android_Toolchain_Linux_x64` path.
2. The restored toolchain exists at `/home/workdir/Pantheon-Portable-Android-Build-Kit`.
3. The manual build compiled resources, Java, and Kotlin without source errors.
4. Five deprecation warnings remain.
5. D8 processing of the Gecko-inclusive payload exceeded the execution window, so a fresh clean APK was not claimed.
6. Static audit result: **118/119**. The failed rule is the obsolete expectation that Krishna label generic adjacent symbol matches as a “pattern.” The RCA requires the opposite: no near-miss semantics without game geometry.

## 3. Source inventory

| Area | Production files | Role |
|---|---:|---|
| Root `pantheon` package | 35 | Activities, browser router, coordinator, legacy controllers, state, diagnostics |
| `proofcore` | 16 | Evidence chain, WAL, checkpoint signing, bundle verification |
| `proofshield` | 8 | Evidence bus, decoder, round assembler, intelligence, adjudication |
| `proofshield.evasion` | 7 | Settlement, provider identity, drift, leakage, state-conditioned models |
| `shield` | 9 | Indra/Surya/Chandra/Lakshmi/Krishna/Parvati and bridge |
| `userprotection` | 4 | Loss/time protections and user-facing explanation |
| `ui` | 2 | HUD and floating notification |
| Prime source set | 4 | Gecko runtime/session, engine, extension manager |
| Unit-test source files | 3 | JVM-only tests |
| Android instrumentation tests | 0 | Major validation gap |

## 4. Current architecture

The project is not consistently MVVM, MVI, or Clean Architecture. It is an activity-driven service/coordinator architecture with singleton-style and object-based detector state.

```text
SplashActivity
  -> BrowserActivity (:browser process)
       -> ShieldCoordinator
       -> ShieldRouter
            -> PrimeEngine / EchoEngine / BeaconMonitor
       -> HudManager

Prime/Echo/Beacon observations
  -> ShieldEvent (string event type)
  -> ShieldEventIngress
  -> ShieldCoordinator.process()
       -> PayloadDecoder
       -> GenericRoundAssembler
       -> FraudIntelligenceEngine
       -> EvasionFusionEngine
       -> legacy Shiva/Ganesha/Krishna/Arjuna controllers
       -> PantheonBridge (Indra/Surya/Chandra/Lakshmi/Krishna/Parvati)
       -> EvidenceBus
       -> ProofCoreCoordinator / CriticalEvidenceJournal
       -> UserProtectionManager
       -> ShieldStateStore + Parvati state
  -> ShieldSystemSnapshot
  -> HUD / Diagnostics / Incident Export
```

## 5. Existing RCA remediations to preserve

These implementations are present and should be adapted, not discarded:

- `ShieldEventIngress`: bounded priority queues with rejection counters.
- `CriticalEvidenceJournal`: encrypted app-private critical-evidence WAL.
- `ProofCoverageManifest`: signed coverage semantics.
- `ShieldSystemSnapshot`: revision-checked projection for HUD/diagnostics/export.
- `EngineDiagnosticsRegistry`: staged Prime/Echo startup diagnostics.
- `ShieldRouter`: preserves Prime exceptions and falls back to Echo.
- Dynamic navigation message: no per-site Shield URL registration requirement.
- HUD bubble/compact/expanded modes with persistent position.
- Payload decoder and generic round assembler foundations.
- Settlement, provider identity, state-conditioned distribution, semantic comparison, and predictive leakage components.

## 6. Critical findings

### P0 — Evidence-contract and truth-state risks

1. **Stringly typed event contract**  
   `ShieldEvent.type` drives large `when` statements and priority selection. Misspellings or producer/consumer drift compile successfully.

2. **Coordinator is an architectural choke point**  
   `ShieldCoordinator.kt` is 876 lines with 54 functions and owns too many responsibilities.

3. **Two live state systems**  
   `ShieldStateStore/ShieldState` and `shield.Parvati/ShieldStateSnapshot` overlap. The HUD merges them after the fact.

4. **Proof and readiness remain derived from mutable counters**  
   Typed evidence provenance and explicit classification reasons are not yet the primary source of truth.

5. **Near-match semantics conflict with RCA**  
   `shield.Krishna` sets `nearMatchPattern=true` from any two-of-three adjacent scalar tokens. No reel geometry, payline, symbol role, or expected distribution is known.

### P1 — Build, testing, and lifecycle risks

1. **Broken portable Gradle launcher**  
   The project wrapper points to an obsolete absolute path.

2. **Gradle/manual build inconsistency**  
   Gradle declares compileSdk 36 while the manual build compiles against API 35.

3. **No instrumentation tests**  
   Browser process death, Activity recreation, HUD motion, WebView/Gecko behavior, Keystore, FileProvider, and incident export are untested on Android.

4. **Deprecated navigation/system-window APIs**  
   `onBackPressed`, `setDecorFitsSystemWindows`, and secure-hardware inspection APIs generate warnings.

5. **Large unshrunk APK**  
   Gecko resources/native libraries produce a very large package and slow D8 execution.

6. **Activity-owned runtime**  
   Browser and Shield startup are tightly coupled to Activity lifecycle. Process recovery must remain explicit.

### P2 — Maintainability and analytical risks

1. Root package mixes UI, security, browser, diagnostics, and domain logic.
2. Provider identity and schema components are not yet a persistent adaptive registry.
3. Financial/nonfinancial observation separation exists partially in Lakshmi but is not expressed as a canonical classifier contract.
4. Generic round assembly still depends on loosely mapped fields.
5. Static verification scripts assert implementation strings rather than behavior in several cases.
6. Existing unit tests include a now-invalid near-match expectation.

## 7. Counterexamples that constrain the design

- A page can emit thousands of metadata events and zero complete rounds. Engine activity is not proof readiness.
- A valid high-volatility game can return 0% RTP over a short sample. Loss alone is not manipulation evidence.
- A balance, jackpot pool, promotional total, or maximum payout can be a positive number without being a round win.
- Two operators can share a game platform, and one operator can rotate several domains. Domain alone is not provider identity.
- JSON-to-CBOR drift can be a normal deployment change, not fraud.
- A signed empty checkpoint proves integrity of empty bytes, not evidence completeness.

## 8. Phase 1 target architecture decision

Introduce a typed canonical evidence boundary immediately after transport capture:

```text
TransportObservation (Prime/Echo/Beacon specific)
  -> ObservationSanitizer
  -> CanonicalEvent sealed hierarchy
  -> PriorityIngress<CanonicalEvent>
  -> Decoder / Adaptive Adapter / Round Assembler
  -> Reconciliation / Intelligence
  -> Durable Evidence + Proof
  -> Canonical ShieldTruthState
  -> HUD / Diagnostics / Protection
```

The canonical model must carry:

- event ID and session ID;
- timestamp and source layer;
- origin/frame/document identity;
- confidence and limitations;
- payload hash/truncation/redaction metadata;
- evidence links used to derive each round or finding.

## 9. Phase 1 acceptance assessment

| Acceptance criterion | Current status |
|---|---|
| No module becomes active from engine readiness alone | Mostly met; unused `setAllModules()` remains and module semantics are still duplicated |
| Every event carries source, confidence, limitations | Foundation implemented through `CanonicalEvent`; downstream migration remains |
| Zero-round session always resolves to P0 | Implemented in current proof path and covered by existing proof tests |
| HUD snapshots cannot mix revisions | Partially met by `ShieldSystemSnapshot`; dual-state sources remain |
| Standard Gradle baseline builds | Not met; wrapper path is broken |
| Static audit fully green | Met: Hydra 119/119 and all ProofShield phase audits pass |

## 10. Phase 2 entry conditions

Phase 2 should begin with three tightly bounded changes:

1. Add typed canonical event contracts and adapters from legacy `ShieldEvent`.
2. Replace near-match/near-miss naming with neutral symbol-adjacency observations and update tests/audits.
3. Repair the portable Gradle launcher and align compile SDK definitions.

No advanced provider learner should be added before these contracts are stable.


## 11. Phase 1 implementation checkpoint

Implemented after the baseline audit:

- Added a sealed `CanonicalEvent` hierarchy with source, origin, confidence, limitations, priority, session/journey/frame/document identity, and typed event categories.
- Added deterministic legacy-to-canonical adaptation while preserving existing browser producers.
- Centralized priority classification so ingress and evidence publication cannot diverge.
- Complete financial spins are critical; incomplete/DOM-only observations remain normal.
- Replaced Krishna near-match language with neutral adjacency metadata and explicit unsupported near-miss semantics.
- Repaired the malformed Phase 2 static-audit script.
- Added canonical event contract tests and an offline JVM test runner.

Validation at checkpoint:

- Production Kotlin compile: PASS
- Hydra static audit: 119/119
- ProofShield phase audits: all PASS
- JavaScript capture fixtures: PASS
- JVM tests: 46/46 PASS
