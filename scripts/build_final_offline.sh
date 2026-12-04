#!/usr/bin/env bash
set -euo pipefail
TOOLCHAIN_ROOT="${1:-}"
if [[ -z "$TOOLCHAIN_ROOT" || ! -x "$TOOLCHAIN_ROOT/scripts/build-offline.sh" ]]; then
  echo "Usage: $0 /path/to/Gaurishankar_Offline_Android_Toolchain_Linux_x64" >&2
  exit 2
fi
PROJECT_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$PROJECT_ROOT"
node --check app/src/main/assets/extensions/gaurishankar-shield/background.js
node --check app/src/main/assets/extensions/gaurishankar-shield/content.js
node --check app/src/main/assets/extensions/gaurishankar-shield/probe.js
node scripts/probe-smoke.mjs
./scripts/verify_fourcore_static.py
exec "$TOOLCHAIN_ROOT/scripts/build-offline.sh" "$PROJECT_ROOT" \
  clean :app:testDebugUnitTest :app:assembleDebug :app:verifyChecksum
