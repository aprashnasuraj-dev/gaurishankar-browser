# Gaurishankar Android build infrastructure v3 — 2026-12-03

This is an uncommitted CI overlay, not the complete Android project or a new APK.
Base: Gaurishankar-APK-CI-bootstrap-v2.zip SHA256
9584c1b6d9841602fd84b4f98d744d0d7c9aa15c75e3cde1c82ccfdb87586e58.
Target: aprashnasuraj-dev/gaurishankar-browser, main at
4e0f34417c8efb4a8bdf4bbf797b5bf0b683446e. The connected account lacks push access.
Preserve the legacy release publisher, releases and source provenance. No PR.

## Changes from v2

- Separate protected Play upload key for AAB signing. APK signer and Play upload
  certificate need not be the same. `ci/sign-bundle.sh` uses the JDK signer,
  verifies original and signed payload entries with `ci/VerifyBundle.java`, and
  reruns the native audit. Payload verification is not bundletool structural validation.
- Both signed artifacts are labeled **unqualified** before runtime checks.
- The signed workflow dispatch now requires two dedicated self-hosted ARM64-device
  jobs with actual page sizes 4096 and 16384. `ci/qualify-runtime.sh` requires
  install/launch/crash/foreground checks, fresh install and verified cleanup.
- `ci/release-evidence.py` checks matching commit, run ID, attempt, APK digest,
  distinct device IDs, page size and report file digests; requires both jobs.
  These are consistency checks within trusted CI, not independent attestation.
- Successful gate emits a **smoke-verified candidate**, never a production-approved
  release. No automatic publishing, release deletion or Play submission.
- Artifact names include the run attempt. Rerun ALL jobs after a failure; a
  partial rerun may lack inputs from the current attempt and fails closed.
- Run tests after JDK setup. Existing 21 tests remain unchanged.

## Prerequisites and integration

Restore full canonical source or the five original Pantheon portable toolkit
parts, verify checksums and inventory, compare source against historical app
identity and review its license and dependency provenance. The source overlay
currently fails preflight for 5 modules, 5 libraries and verification metadata.
No synthetic modules, generic replacement engine, fake locks or fake metadata.
Review recovery-baseline versions in `ci/toolchain.env` against canonical source.
Create and review genuine dependency locks and verification metadata after
verified dependency resolution. Ensure the GitHub installation grants workflow
write access and main allows the authorized fast-forward commit. Retain existing
source and release history; copy this overlay without deleting unrelated files.

Local build: `bash ci/build-apk.sh release`; then `BUILD_CACHE_MODE=warm-offline
bash ci/build-apk.sh release` in the same persistent cache. The GitHub workflow
uses a cold isolated cache on manual dispatch with cache_seed=cold; repeat
compilation offline with build-cache disabled. Byte equality is recorded, not
assumed. Dependency verification requires authentic lockfiles and metadata.

## Protected signing and devices

Configure owner-controlled `android-production` GitHub environment (restrict to
main, protect access). Never commit private keys. APK signing uses existing
ANDROID_KEYSTORE_B64, ANDROID_KEY_ALIAS, ANDROID_STORE_PASSWORD,
ANDROID_KEY_PASSWORD and the ANDROID_SIGNER_SHA256 variable. For AAB use
ANDROID_UPLOAD_KEYSTORE_B64, ANDROID_UPLOAD_KEY_ALIAS,
ANDROID_UPLOAD_STORE_PASSWORD, ANDROID_UPLOAD_KEY_PASSWORD secrets and
ANDROID_UPLOAD_SIGNER_SHA256 variable. Do not use the published historical
sample key. The real keys have not been configured or tested. Workflow dispatch
mode=signed, cache_seed=cold triggers build, protected signing and runtime gate.

Provision separate trusted dedicated runners labeled `gaurishankar-android` plus
`android-4096` or `android-16384`. Configure ANDROID_SERIAL,
DEDICATED_TEST_DEVICE=yes and ANDROID_SDK_ROOT on each runner. Devices must be
ARM64, API 35+, correct actual page size, with no installed Gaurishankar app.
Keep runner access restricted to trusted code; never connect a personal phone.
Missing runners cause the runtime workflow to remain queued. Failed device
checks can leave the test installation in place; manually reset dedicated
runner/device state before repeating the full workflow. No signing secrets are
passed to runtime jobs.

## Still required before production readiness

Real Android compilation, JUnit/Lint and Gradle lock verification; exact
cold/warm CI evidence; owner-approved production signing; actual APK ZIP
alignment and native ELF checks; bundletool structural and generated split APK
validation; real device smoke checks; source-specific functional browser tests
(navigation, controlled local test pages, lifecycle, permissions, downloads,
privacy and engine regression); actual Android release target API and current
engine security review. No real device or CI build ran in this session. Tests
use synthetic bundle payloads, disposable keys, and mock device/evidence
fixtures. Smoke gating cannot replace functional regression or Play acceptance.
