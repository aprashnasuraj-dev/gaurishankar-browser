# Source import provenance

Base source: `Pantheon_ProofShield_v5.1.0_Final_Source.zip` from the authorized AndroidToolkit Persistent Backup.

Reconciliation overlay: `Gaurishankar-Portable-Setup-2026-09-07.zip`, saved September overlay for package identity `com.gaurishankar.browser` and the browser module map.

The original September overlay was not fully recoverable. The five historically missing module directories (`feature-hud`, `feature-modes`, `data-local`, `security`, `webext-core`) are explicitly reconstructed from the preserved engineering blueprint and checkpoint reports; see `SEPTEMBER_RECONSTRUCTION_PROVENANCE.md`.

The APK-producing v3 GitHub workflow is preserved byte-for-byte under `.github/workflows-disabled/build-android.yml`. It is deliberately inactive while the instruction is "do not make an APK yet".
