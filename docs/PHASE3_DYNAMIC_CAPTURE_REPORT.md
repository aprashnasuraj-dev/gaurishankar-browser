# Phase 3 Completion Report — Bounded Dynamic URL Capture

## Status

Completed against the ProofShield v5.1 source tree on 2026-07-24.

## Architectural outcome

Every top-level URL observed by Pantheon automatically enters the Shield journey pipeline. There is no provider-registration, Shield allow-list, or per-site protection URL setting. The only persisted URL setting is the neutral destination used by user-protection cool-off actions.

The implemented path is:

```text
Active navigation
  -> journey/origin transition
  -> bounded Prime or Echo producer
  -> native WebSocket privacy sanitizer
  -> priority-aware ingress
  -> canonical evidence / decoder
  -> root capture-health state
  -> revision-checked system snapshot
  -> HUD, diagnostics, and incident export
```

## Implemented controls

- Prime and Echo automatically observe accessible page transports.
- WebSocket text detection prefixes are limited to 256 bytes.
- Hashing is limited to 65,536 bytes.
- Binary frame bodies are never retained.
- Credential-bearing text is redacted and its payload hash is withheld.
- Producer frame processing is rate-limited and in-flight bounded.
- Kotlin applies a second producer-independent privacy boundary.
- WebSocket observations use the bounded normal lane; derived contradictions and capture failures use critical evidence paths.
- Root state records only counts and bounded last-frame metadata.
- WebSocket metrics reset when the origin journey changes.
- HUD and diagnostics report frame count, redactions, size, direction, type, and hash scope.
- Capture gaps and shedding are visible and reduce proof confidence.

## Validation

- Dynamic capture static audit: 20/20.
- Hydra static audit: 119/119.
- Historical ProofShield phase audits: all green.
- Prime JavaScript fixture: pass.
- Echo JavaScript fixture: pass.
- JVM behavioral tests: 61/61.
- Stress fixture submitted 100,000 telemetry events into a 16-entry lane, counted 99,984 sheds, admitted a critical round independently, and dequeued critical evidence first.

## Known limitations

- Echo injection occurs after WebView page lifecycle callbacks and can miss bootstrap traffic.
- Cross-origin frames may be inaccessible.
- Encrypted or opaque payloads remain metadata-only.
- A WebSocket frame count proves observation, not successful round reconstruction.
- Physical-device and provider diversity testing remains a Phase 8 release gate.
