# Gaurishankar Browser — Play Store Working Kit

Permanent GitHub release:

https://github.com/aprashnasuraj-dev/gaurishankar-browser/releases/tag/v0.1.0-playstore-kit

## Preserved files

1. `Gaurishankar-0.1.0-test-arm64.apk` — signed arm64 test APK — 169,908,947 bytes
2. `Gaurishankar-0.1.0-unsigned.aab` — unsigned Android App Bundle
3. `Gaurishankar-0.1.0-test-signed.aab` — test-signed Android App Bundle
4. `Gaurishankar-0.1.0-test.apks` — bundletool APKS archive
5. `Gaurishankar-0.1.0-bundletool-universal-test.apk` — bundletool universal test APK
6. `mapping.txt` — R8 deobfuscation mapping
7. `gaurishankar-test-upload.jks` — TEST upload keystore
8. `TEST-KEY-README.txt` — test-key credentials/instructions
9. `test-key-certificate.txt` — test-key certificate report
10. `icon-512.png` — Play Store 512×512 icon
11. `feature-graphic-1024x500.png` — Play Store 1024×500 feature graphic
12. `SHA256SUMS.txt` — original release-kit SHA-256 manifest
13. `README-RELEASE-KIT.txt` — release-kit README
14. `EMULATOR_RUNTIME_BLOCKER.txt` — emulator/runtime validation blocker report
15. `design-preview-01-hud.png` — design-preview screenshot
16. `design-preview-02-lite.png` — design-preview screenshot
17. `design-preview-03-evidence.png` — design-preview screenshot
18. `PLAYSTORE-KIT-SHA256.txt` — GitHub-side verification manifest generated during publication

## Key integrity values

- Signed arm64 test APK SHA-256: `341f6afb2a858c0b177a1e67d10a6b83eb85492771276d790e40538c307d9f9c`
- Test-signed AAB SHA-256: `a2a1aa9caffb2025f8982071ae777d449a720c7e04b402c4d3ccd6c998d8843c`

The publication workflow verified every preserved file against the original local hashes before creating the GitHub release.

## Important

- The included `.jks` is a **TEST key only**. It is not a production Google Play upload/app-signing key.
- The three `design-preview-*` images are working design assets, not emulator-validated screenshots.
- Genuine emulator validation was not completed in the original environment; keep `EMULATOR_RUNTIME_BLOCKER.txt` with the kit until that validation is completed.
- The GitHub repository is currently private; release assets require access to the connected GitHub account.
