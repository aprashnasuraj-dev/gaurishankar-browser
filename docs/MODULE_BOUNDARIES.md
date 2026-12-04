# Gaurishankar module boundaries

This repository contains a recovered Pantheon browser shell plus the Gaurishankar product architecture. The module names are not capability claims.

## Production Android modules in this milestone

- `engine-gecko`: GeckoRuntime/GeckoSession ownership and engine event adapter only. No product storage or feature policy.
- `feature-hud`: passive Android network/traffic observation plus conservative slow-cause classification. No automatic active probing.
- `feature-modes`: Android network context plus Full/Balanced/Lite/Text policy resolution. No Gecko implementation dependency.
- `data-local`: Room database, typed repositories, authenticated-encrypted evidence-note persistence, private-tab persistence exclusion, and atomic app-owned asset storage. No GeckoSession objects cross the storage boundary.
- `security`: Android Keystore AES-GCM, bounded key lifecycle, and conservative credential redaction/retention contracts. No custom cipher or password vault.
- `webext-core`: strict, versioned, bounded validation for untrusted page messages, including exact numeric conversion and envelope/payload allowlists. No product decisions.

## Kernel/domain boundaries

- `core-model` owns serializable domain types only.
- `browser-kernel` owns tab/session state reduction, navigation classification, and the engine-neutral `BrowserEngine` contract.
- Gecko classes are forbidden in `core-model`, `browser-kernel`, `data-local`, `security`, and all `feature-*` modules except `engine-gecko`.
- Android UI types are forbidden in `core-model` and `browser-kernel`.

## Contract-only feature modules

The following modules now contain explicit interfaces/models instead of empty scaffolds, but they are **not complete feature implementations**:

`feature-notes`, `feature-offline`, `feature-privacy`, `feature-identity`, `feature-downloads`, `feature-permissions`, `feature-bookmarks`, `feature-pdf`, `feature-screenshot`, `feature-ocr`, `feature-spaces`, `feature-accessibility`, `feature-utility`, `feature-ai-readonly`, and `test-site-suite`.

They exist to make dependency direction reviewable before UI/runtime implementation. No release claim should infer feature completeness from their presence.

## Legacy shell boundary

The recovered `app/src/main` and `app/src/prime` Pantheon code remains intact for provenance and later migration. It still contains legacy Gecko and HUD implementations used by the historical shell. The app now obtains the Gecko runtime dependency through `engine-gecko`; new engine work belongs there, while the four inherited `app/src/prime` compatibility files remain a deliberate migration bridge. New Gaurishankar source must target the module boundaries above; migration of legacy runtime wiring should be incremental and device-validated rather than rewritten blindly.
