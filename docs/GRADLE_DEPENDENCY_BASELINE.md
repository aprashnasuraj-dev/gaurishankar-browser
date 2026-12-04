# Gradle dependency baseline

This baseline preserves the recovered Gradle/AGP pairing while correcting Kotlin to a supported line:

- Gradle 8.13
- Android Gradle Plugin 8.13.2
- Kotlin 2.4.21
- compile/target SDK 35 for the recovered application
- Java/Kotlin bytecode target 17
- Room 2.8.5 for the new `data-local` Android implementation

The repository uses strict Gradle dependency locking for every project/configuration and Gradle dependency verification with SHA-256 metadata. Local recovered binaries under `app/libs` are separately pinned by `ci/recovered-dependencies.json` because Gradle verification metadata does not authenticate ordinary local file dependencies.

`ci/resolve-dependency-graph.init.gradle` resolves dependency graphs for reviewed lock generation without forcing AGP secondary artifacts; real source compile/test tasks materialize artifact hashes for verification metadata. Source validation compiles modules and the app's debug source sets but intentionally does not invoke APK/AAB packaging or signing tasks.

The APK workflow remains preserved at `.github/workflows-disabled/build-android.yml` and must stay disabled until an explicit APK build request.

Kotlin 2.4.21 replaces the recovered 2.2.21 KGP pin because Kotlin 2.2 is not supported with AGP 8.13.2; Gradle remains 8.13 and AGP remains 8.13.2.
