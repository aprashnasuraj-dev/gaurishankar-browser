#!/usr/bin/env bash
set -euo pipefail

MODE="${1:-}"
case "$MODE" in
  generate|strict) ;;
  *) echo "usage: $0 {generate|strict}" >&2; exit 2 ;;
esac

BASE=(bash ci/bootstrap-gradle.sh --init-script ci/dependency-locks.init.gradle)
SOURCE_TASKS=(
  :core-model:test
  :browser-kernel:test
  :engine-gecko:compileDebugKotlin
  :engine-gecko:compileReleaseKotlin
  :feature-hud:testDebugUnitTest
  :feature-hud:compileReleaseKotlin
  :feature-modes:testDebugUnitTest
  :feature-modes:compileReleaseKotlin
  :data-local:testDebugUnitTest
  :data-local:compileReleaseKotlin
  :security:testDebugUnitTest
  :security:compileReleaseKotlin
  :webext-core:testDebugUnitTest
  :webext-core:compileReleaseKotlin
  :feature-notes:compileKotlin
  :feature-offline:compileKotlin
  :feature-privacy:compileKotlin
  :feature-identity:compileKotlin
  :feature-downloads:compileKotlin
  :feature-permissions:compileKotlin
  :feature-bookmarks:compileKotlin
  :feature-pdf:compileKotlin
  :feature-screenshot:compileKotlin
  :feature-ocr:compileKotlin
  :feature-spaces:compileKotlin
  :feature-accessibility:compileKotlin
  :feature-utility:compileKotlin
  :feature-ai-readonly:compileKotlin
  :test-site-suite:compileKotlin
  :app:compileDebugKotlin
  :app:compileDebugJavaWithJavac
  :app:compileReleaseKotlin
  :app:compileReleaseJavaWithJavac
)

if [[ "$MODE" == generate ]]; then
  "${BASE[@]}"     --write-locks     --write-verification-metadata sha256     "${SOURCE_TASKS[@]}"
  "${BASE[@]}"     --write-locks     --write-verification-metadata sha256     :app:dependencies --configuration debugRuntimeClasspath
  "${BASE[@]}"     --write-locks     --write-verification-metadata sha256     :app:dependencies --configuration releaseRuntimeClasspath
else
  "${BASE[@]}"     --dependency-verification=strict     "${SOURCE_TASKS[@]}"
  "${BASE[@]}"     --dependency-verification=strict     :app:dependencies --configuration debugRuntimeClasspath
  "${BASE[@]}"     --dependency-verification=strict     :app:dependencies --configuration releaseRuntimeClasspath
fi
