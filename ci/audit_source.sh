#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"
python3 scripts/verify_fourcore_static.py
python3 scripts/verify_proofshield_phase1.py
python3 scripts/verify_proofshield_phase2.py
python3 scripts/verify_proofshield_phase3.py
python3 scripts/verify_dynamic_capture_phase3.py
python3 scripts/verify_proofshield_phase4.py
python3 scripts/verify_proofshield_phase5.py
python3 scripts/verify_proofshield_phase6.py
python3 scripts/verify_proofshield_phase7.py
node --check app/src/main/assets/extensions/gaurishankar-shield/background.js
node --check app/src/main/assets/extensions/gaurishankar-shield/content.js
node --check app/src/main/assets/extensions/gaurishankar-shield/probe.js
node scripts/probe-smoke.mjs
node scripts/proofshield-capture-smoke.mjs
node scripts/echo-websocket-smoke.mjs
