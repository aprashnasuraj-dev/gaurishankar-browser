# Gradle dependency baseline

This baseline intentionally preserves the recovered build pairing:

- Gradle 8.13
- Android Gradle Plugin 8.13.2
- Kotlin 2.2.21
- compile/target SDK 35 for the recovered application
- Java/Kotlin bytecode target 17
- Room 2.8.5 for the new `data-local` Android implementation

The repository uses strict Gradle dependency locking for every project/configuration and Gradle dependency verification with SHA-256 metadata. Local recovered binaries under `app/libs` are separately pinned by `ci/recovered-dependencies.json` because Gradle verification metadata does not authenticate ordinary local file dependencies.

`ci/resolve-dependency-graph.init.gradle` resolves all resolvable configurations only for reviewed lock/metadata generation. Source validation compiles modules and the app's debug source sets but intentionally does not invoke APK/AAB packaging or signing tasks.

The APK workflow remains preserved at `.github/workflows-disabled/build-android.yml` and must stay disabled until an explicit APK build request.
