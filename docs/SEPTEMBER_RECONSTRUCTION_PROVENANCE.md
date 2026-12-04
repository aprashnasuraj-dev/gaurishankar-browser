# September reconstruction provenance

The original September 2026 `com.gaurishankar.browser` overlay was not preserved as a complete source artifact.
The recovered 6 September setup overlay contains the app identity adapter, `core-model`, `browser-kernel`, and scaffolding for several feature boundaries, but it records `feature-hud`, `feature-modes`, `data-local`, `security`, and `webext-core` as missing directories.

The five modules now present in this tree are **reconstructed implementation contracts**, not byte-for-byte recovered source. They are derived from the preserved Gaurishankar Browser engineering blueprint and checkpoint reports:

- `feature-hud`: dependency-light signal model and conservative slow-cause classifier.
- `feature-modes`: Full/Balanced/Lite/Text policy resolution and local policy receipts.
- `data-local`: transaction, migration, and atomic asset-storage boundaries; no engine objects.
- `security`: Keystore/authenticated-encryption interfaces, retention policy, and conservative redaction rules; no custom cipher.
- `webext-core`: versioned untrusted-message envelopes and native-side validation bounds.

Android-specific Room, Keystore, Gecko timing adapters, and UI implementations remain separate later work. Module names alone must not be treated as proof those full features are complete.

## December 2026 source-hardening pass

The five reconstructed modules were advanced from contract-only placeholders into compileable Android implementations while retaining the original provenance boundary:

- `feature-hud`: passive Android connectivity/TrafficStats sampling plus conservative classification.
- `feature-modes`: Android network context and deterministic policy resolution.
- `data-local`: Room entities/DAOs/repositories plus an atomic app-owned encrypted asset store.
- `security`: Android Keystore AES-GCM key management/encryption.
- `webext-core`: strict typed JSON validation for untrusted WebExtension messages.

This is new engineering derived from the preserved blueprint, **not recovered September byte-for-byte source**. The legacy Pantheon shell remains preserved for later incremental migration and device validation.
