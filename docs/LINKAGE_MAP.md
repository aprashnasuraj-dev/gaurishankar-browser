# ProofShield v5.1 — Living Linkage Map

**Revision:** Phase 1 canonical boundary implemented, 2026-07-24  
**Rule:** Update this file whenever a feature, contract, state field, producer, consumer, persistence path, or user-visible claim changes.

## A. System linkage matrix

| Capability | Producers | Canonical boundary target | Consumers | Persistence/proof | UI/diagnostics | Planned phase |
|---|---|---|---|---|---|---|
| Navigation and active URL | BrowserActivity, PrimeEngine, EchoEngine | `NavigationObserved` (implemented adapter) | Journey coordinator, provider learner, coverage tracker | Coverage manifest | Address bar, HUD coverage | 1, 3 |
| Engine readiness/failure | ShieldRouter, PrimeEngine, EchoEngine, runtime holder | `EngineFailureObserved` implemented; engine-state reducer pending | Truth-state reducer, diagnostics | Critical WAL for failures | HUD engine line, incident report | 1, 7 |
| HTTP request/response | Prime extension, Echo hooks | `TransportObserved`, `PayloadObserved` | Decoder, endpoint learner, schema learner | Evidence bus; critical only when derived | HUD transport/coverage | 1, 3, 4 |
| WebSocket metadata | Echo/Prime capture | `WebSocketFrameObserved` | Format detector, endpoint/protocol learner | High bounded lane; critical derived contradictions only | HUD count/last frame | 3 |
| Payload decoding | PayloadDecoder | `DecodedPayloadObserved` | Adaptive mapper, schema comparator, round assembler | Decoder path/hash in evidence | HUD decoder level/opaque count | 3, 5 |
| Provider fingerprint | Indra, ProviderIdentityGraph | `ProviderIdentityObserved` | Adapter registry, drift logic | Encrypted versioned registry | HUD provider learning | 4 |
| Field mapping | New adaptive mapper, Surya | `FieldHypothesisObserved` | Round assembler, reconciliation | Adapter registry revisions | Expanded HUD/diagnostics | 4, 5 |
| Schema/config drift | Surya, SemanticConfigComparator, KrishnaController | `SchemaDriftObserved` | Confidence reducer, adapter relearning, fusion | Evidence bus; critical only with contradiction | HUD drift/limitations | 5, 6 |
| Round candidate | Decoder + adaptive mapper | `RoundCandidateObserved` (implemented adapter) | Financial classifier, round assembler | Partial evidence | HUD partial rounds | 2, 4, 5 |
| Financial round | Lakshmi classifier + assembler | `FinancialRoundCompleted` (implemented adapter; classifier pending) | RTP, state-conditioned model, protection | Critical/durable evidence | HUD valid rounds/RTP gate | 2, 6, 7 |
| Balance update | Adaptive mapper | `BalanceObserved` | Reconciliation, protection | Durable when linked to settlement | HUD balance update count | 2, 6 |
| Settlement consistency | SettlementConsistency | `SettlementObserved`, `IntegrityContradiction` | Fusion, proof grade, user protection | Critical WAL + ProofCore | HUD/incident warning | 6, 7 |
| Statistical intelligence | FraudIntelligenceEngine, evasion models | `IntelligenceFindingObserved` | Parvati adjudicator, protection | Proof evidence only when gates pass | HUD finding with sample/limits | 6 |
| Proof chain/checkpoint | EvidenceBus, ProofCoreCoordinator | `ProofCoverageManifest` | Verifier/export | Encrypted journal, signed checkpoint | HUD P0-P4, incident export | 7 |
| User protection | UserProtectionManager | `ProtectionStateObserved` | Navigation gate/cool-off | Preferences and incident state | HUD risk/action | 5, 7 |
| Unified system state | New truth-state reducer | `ShieldTruthState` | HUD, diagnostics, exporter | Included in coverage manifest | Bubble/compact/expanded/incident | 1, 7 |

## B. Current concrete dependencies

```text
BrowserActivity / BasicBrowserActivity
  -> ShieldCoordinator
  -> ShieldRouter
  -> HudManager

ShieldRouter
  -> PrimeEngine OR EchoEngine
  -> BeaconMonitor
  -> EngineDiagnosticsRegistry

ShieldCoordinator
  -> ShieldEventIngress
  -> ShieldStateStore
  -> PayloadDecoder
  -> GenericRoundAssembler
  -> FraudIntelligenceEngine
  -> EvasionFusionEngine
  -> EvidenceBus
  -> ProofCoreCoordinator
  -> CriticalEvidenceJournal
  -> PantheonBridge
  -> UserProtectionManager

PantheonBridge
  -> Indra
  -> Surya
  -> Chandra
  -> Lakshmi
  -> Krishna
  -> Parvati

ShieldSystemSnapshot
  <- ShieldStateStore
  <- Parvati
  <- EvidenceBus
  <- ProofCore
  <- ingress
  <- protection
  <- circuit registry
  -> HUD / diagnostics / incident export
```

## C. Coupling to remove

| Current coupling | Failure mechanism | Replacement |
|---|---|---|
| `ShieldEvent.type: String` across all layers | Producer/consumer drift compiles silently | Sealed canonical event hierarchy |
| Coordinator directly invokes every detector | 876-line choke point and broad regression surface | Staged pipeline interfaces |
| `ShieldStateStore` plus `Parvati` state | HUD may merge semantically different moments | One reducer-owned `ShieldTruthState` |
| Detector results directly mutate UI-facing health | Readiness can overstate evidence | Evidence-based state reduction |
| Priority selected from string event name | Unknown types fall to telemetry silently | Priority property on typed event |
| Proof grade from counters without typed derivation record | Hard to explain/verify | Signed grade derivation and limitations |
| Domain-centric provider identity | Shared platforms/domain rotation misclassified | Composite fingerprint plus adapter revision |

## D. Phase dependency chain

```text
Phase 1: canonical contracts + truth state
  -> Phase 2: financial classification and round assembly
      -> Phase 3: bounded dynamic transport capture
          -> Phase 4: provider fingerprint and registry
              -> Phase 5: semantic mapping and self-healing
                  -> Phase 6: settlement/math intelligence
                      -> Phase 7: durable proof + honest HUD/diagnostics
                          -> Phase 8: build/test/release qualification
```

Parallel-safe work after Phase 1 contracts freeze:

- Build launcher and SDK alignment
- Deprecation cleanup
- Unit-test expansion
- HUD layout/accessibility polish
- Static audit modernization

Not parallel-safe before contract freeze:

- Provider adapter persistence
- Round assembler rewrite
- Proof-grade changes
- Cross-detector state integration

## E. Current truth-state mapping

| Truth dimension | Current fields | Target owner | Notes |
|---|---|---|---|
| Engine availability | ring, engineHealth, engineStage, engineFailure | Engine state reducer | Independent from capture |
| Capture coverage | captureStatus, pageCoverage, gaps, decoder level | Coverage reducer | Must include frame/transport limitations |
| Round completeness | completeRounds, partialRounds | Financial pipeline | Separate balance/config counters needed |
| Proof grade | proofGrade, proofExplanation | Proof adjudicator | Must be constrained by signed coverage |
| Provider learning | providerIdentity/providerHost and Indra snapshot | Adaptive registry | Current fields are insufficient |
| User risk | protection snapshot | Protection manager | Must not be conflated with fraud integrity |

## F. Verification linkage

| Requirement | Verification type |
|---|---|
| Canonical event serialization/versioning | JVM unit/property tests |
| Queue priority and saturation | JVM concurrency tests |
| Browser/process lifecycle | Android instrumentation + physical device |
| WebSocket bounds/redaction | JVM fixtures + WebView/Gecko integration |
| Round classification | Deterministic JVM fixtures |
| Provider relearning/persistence | JVM storage tests + restart instrumentation |
| Settlement math | Deterministic fixtures with DecimalAmount |
| Proof P0-P4 semantics | JVM verifier and tamper fixtures |
| HUD consistency | reducer tests + screenshot/instrumentation tests |
| APK package/signature/ABI | aapt, zipalign, apksigner, sha256 |


## G. Phase 1 checkpoint status

```text
Legacy browser producers
  -> ShieldEvent
  -> ShieldEventEvidenceAdapter.canonicalize()
  -> CanonicalEvent sealed hierarchy
       -> event-aware priority
       -> evidence attributes/limitations
  -> existing RawEvidence / CanonicalEvidence pipeline
```

The adapter is intentionally transitional. New Phase 2+ components must accept `CanonicalEvent` directly. Existing detector migration will proceed stage-by-stage to avoid a broad rewrite regression.

## Phase 2 stabilization linkage — 2026-07-24

### Financial truth boundary

```text
Prime/Echo observation
  -> CanonicalEventTaxonomy
  -> LakshmiFinancialClassifier
       REAL_ROUND / PARTIAL_ROUND -> GenericRoundAssembler
       BALANCE_ONLY               -> root balance counter only
       CONFIGURATION              -> Surya/Krishna + root config counter
       OUTCOME_ONLY               -> sequence observation only
       UNKNOWN                    -> evidence/diagnostics only
  -> classifier-approved RoundFact
       -> Lakshmi financial buffer
       -> coordinator RTP aggregate (visible after 20 valid rounds)
       -> FraudIntelligenceEngine
       -> UserProtectionManager
       -> Proof/HUD complete-round state
```

### Stabilized invariants

- Raw `spin_observation` events cannot directly update Lakshmi or user-protection loss totals.
- Only an explicit provider round ID plus finite wager and payout can become a complete financial fact.
- Structural configuration keys cannot override an otherwise complete typed round; explicit configuration event types always remain nonfinancial.
- Balance, configuration, and DOM-only outcomes have independent counters and cannot promote proof grade.
- Observed RTP is hidden until the 21st complete financial round.
- Static audits now test completed-fact routing rather than the removed raw-event path.

### Phase 3 dependency

Dynamic URL/WebSocket capture must emit bounded observations into this classifier boundary. Capture code must never bypass it by constructing Lakshmi or user-protection inputs directly.


## Phase 3 linkage — bounded dynamic URL capture

```text
Browser navigation
  -> ShieldCoordinator.observeNavigation
  -> JourneyTracker origin transition
  -> bounded Prime/Echo transport observation
  -> ShieldEventSanitizer privacy boundary
  -> ShieldEventIngress priority lane
  -> canonical EvidenceBus / ProofCore eligibility
  -> ShieldStateStore WebSocket health
  -> ShieldSystemSnapshot
  -> HUD + diagnostics + incident export
```

Rules preserved across later phases:

1. No provider-specific URL must be entered to activate Shield observation.
2. Raw binary WebSocket bodies are never retained.
3. Credential-bearing text prefixes are redacted and unhashed.
4. Raw frame observations are bounded normal evidence, not durable-critical evidence.
5. Only derived contradictions, capture failures, settlements, and proof-relevant facts enter the critical lane.
6. Per-origin capture metrics reset with journey state.
7. Capture availability, analytical completeness, and proof grade remain independent.

Phase 4 provider learning consumes sanitized canonical observations from this boundary; it must not bypass producer bounds or retain raw payloads.

## Phase 4 linkage — provider-adaptive registry

```text
Sanitized navigation + decoded transport observations
  -> ProviderFingerprintKey (origin/frame/protocol evidence)
  -> ProviderAdaptiveLearner
  -> ProviderAdaptiveRegistry
       -> endpoint recurrence
       -> format observations
       -> request/response correlation
       -> complete/reconciled round metrics
       -> explainable weighted confidence
  -> AndroidEncryptedProviderAdapterStore
       -> bounded encrypted codec
       -> atomic persistence + restart recovery
  -> ShieldStateStore
  -> HUD / diagnostics / signed adaptive export
```

Preserved invariants:

1. Domain name alone is not provider identity.
2. Adapter status is gate-driven; confidence alone cannot produce `VALIDATED`.
3. Learned adapters contain aggregate structure, never credentials or raw payloads.
4. Persistence failure is visible and cannot silently claim successful learning.
5. Relearning retains bounded revision history rather than overwriting prior state invisibly.

## Phase 5 linkage — semantic mapping and schema self-healing

```text
Bounded decoded structure
  -> ProviderSemanticLearner
       lexical score
       type compatibility
       event-context behavior
       reconciliation evidence
  -> FieldHypothesis per CanonicalField
  -> endpoint-scoped SemanticSchema
  -> drift comparison
       INFO / LEARNING / WARNING / CRITICAL
  -> ProviderAdaptiveRegistry revision
  -> financial interpretation gate
       stable schema -> round assembly allowed
       critical financial drift -> analysis suspended
  -> derived critical contradiction evidence
  -> ProofCore + HUD + incident export
```

Safety boundaries:

- Names such as `total`, `maxWin`, and `prizePool` cannot become payout evidence by lexical similarity alone.
- Harmless additive fields do not create critical findings.
- Financial type/meaning changes suspend interpretation while capture continues.
- Three stable endpoint-scoped schema observations are required before drift suspension recovers.

## Phase 6 linkage — mathematical intelligence and claim boundaries

```text
Classifier-approved RoundFact
  -> settlement consistency
  -> state-conditioned payout observations
  -> conservative adaptive RTP analysis
  -> corroboration / finding engine
  -> Parvati proof-grade adjudication
  -> user protection + HUD explanation
```

Unsupported-input rules:

- Near-miss analysis remains unsupported without reel geometry, payline/ways rules, and an expected model.
- Predictive leakage remains inactive without a precommitted local prediction plan and out-of-sample observations.
- Symbol-distribution claims remain inactive without a signed or otherwise defensible expected model.
- Estimated confidence describes evidence quality; it never predicts the next result.

## Phase 7 linkage — durable proof, diagnostics, and adaptive export

```text
ShieldSystemSnapshot (revision checked)
  -> HUD render
  -> diagnostic self-test
  -> ProviderAdaptiveExportSummary
       sanitized adaptive diagnostics
       signed limitations
       bounded signed explanation suffix
  -> ProofCoverageManifest
  -> checkpoint hash + Android Keystore signature
  -> incident ZIP
       diagnostics.txt
       engine_diagnostics.txt
       shield_self_test.txt
       provider_adaptive_diagnostics.txt
       shield_snapshot.txt
       proofcore_bundle.zip
```

The signed manifest records capture limits and adaptive-analysis limitations independently. A healthy cryptographic signature cannot promote incomplete evidence, pending provider validation, suspended financial interpretation, or rejected critical evidence.
