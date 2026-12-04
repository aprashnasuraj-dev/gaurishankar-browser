# Gradle dependency baseline

This baseline preserves the recovered Gradle/AGP pairing while correcting Kotlin to a supported line:

- Gradle 8.13
- Android Gradle Plugin 8.13.2
- Kotlin 2.4.21
- compile/target SDK 35 for the recovered application
- Java/Kotlin bytecode target 17
- Room 2.8.5 for the new `data-local` Android implementation

The repository uses strict Gradle dependency locking for every project/configuration and Gradle dependency verification with SHA-256 metadata. Local recovered binaries under `app/libs` are separately pinned by `ci/recovered-dependencies.json` because Gradle verification metadata does not authenticate ordinary local file dependencies.

`ci/qualify-source-gradle.sh` is the authoritative dependency qualification path. It generates locks and SHA-256 verification metadata by executing the real debug/release source compilation, module unit tests, and app debug/release runtime dependency reports, then repeats the same graph under strict verification. Synthetic AGP metadata/instrumentation configurations are deliberately not used as lock roots because they are not standalone build graphs. Source validation intentionally does not invoke APK/AAB packaging or signing tasks.

The APK workflow remains preserved at `.github/workflows-disabled/build-android.yml` and must stay disabled until an explicit APK build request.

Kotlin 2.4.21 replaces the recovered 2.2.21 KGP pin because Kotlin 2.2 is not supported with AGP 8.13.2; Gradle remains 8.13 and AGP remains 8.13.2.
