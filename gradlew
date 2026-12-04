#!/usr/bin/env sh
set -eu

PROJECT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
TOOLKIT_ROOT=${PANTHEON_TOOLKIT_ROOT:-/home/workdir/Pantheon-Portable-Android-Build-Kit}
GRADLE_BIN=${GRADLE_BIN:-"$TOOLKIT_ROOT/env/gradle-8.13/bin/gradle"}

if [ ! -x "$GRADLE_BIN" ]; then
  if command -v gradle >/dev/null 2>&1; then
    GRADLE_BIN=$(command -v gradle)
  else
    echo "Gradle executable not found. Set PANTHEON_TOOLKIT_ROOT or GRADLE_BIN." >&2
    exit 127
  fi
fi

export JAVA_HOME=${JAVA_HOME:-"$TOOLKIT_ROOT/env/jdk-21"}
export ANDROID_HOME=${ANDROID_HOME:-"$TOOLKIT_ROOT/env/android-sdk"}
export ANDROID_SDK_ROOT=${ANDROID_SDK_ROOT:-"$ANDROID_HOME"}
export GRADLE_USER_HOME=${GRADLE_USER_HOME:-"$TOOLKIT_ROOT/cache/gradle"}

printf 'sdk.dir=%s\n' "$ANDROID_HOME" > "$PROJECT_DIR/local.properties"
exec "$GRADLE_BIN" --project-dir "$PROJECT_DIR" "$@"
