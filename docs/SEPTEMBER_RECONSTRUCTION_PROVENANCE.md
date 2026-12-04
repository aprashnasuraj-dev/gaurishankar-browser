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
