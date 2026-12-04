#!/usr/bin/env bash
set -euo pipefail
here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
source "$here/toolchain.env"
cache=${GRADLE_DOWNLOAD_CACHE:-"${HOME}/.cache/gaurishankar"}
mkdir -p "$cache"
archive="$cache/gradle-${GRADLE_VERSION}-bin.zip"
(
  flock 9
  if ! printf '%s  %s\n' "$GRADLE_SHA256" "$archive" | sha256sum --check --status; then
    [[ "${REQUIRE_CACHED_GRADLE:-0}" != 1 ]] || { echo "Verified cached Gradle distribution required" >&2; exit 1; }
    tmp=$(mktemp "$cache/gradle.XXXXXX")
    trap 'rm -f "$tmp"' EXIT
    curl --fail --silent --show-error --location --retry 3 --proto '=https' --proto-redir '=https' --output "$tmp" "https://services.gradle.org/distributions/gradle-${GRADLE_VERSION}-bin.zip"
    printf '%s  %s\n' "$GRADLE_SHA256" "$tmp" | sha256sum --check --status
    mv "$tmp" "$archive"
  fi
) 9>"$cache/download.lock"
# Extract into a private temporary directory; never execute a previously modified installation.
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
unzip -q "$archive" -d "$work"
"$work/gradle-${GRADLE_VERSION}/bin/gradle" "$@"
