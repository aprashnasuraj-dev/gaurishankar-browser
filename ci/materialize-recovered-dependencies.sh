#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SRC=${1:-${GAURISHANKAR_RECOVERED_DEPS_DIR:-}}
if [[ -z "$SRC" ]]; then
  echo "usage: $0 <directory-containing-recovered-app-libs>" >&2
  exit 64
fi
mkdir -p "$ROOT/app/libs"
python3 - "$ROOT" "$SRC" <<'PY'
import hashlib,json,shutil,sys
from pathlib import Path
root=Path(sys.argv[1]); src=Path(sys.argv[2])
manifest=json.loads((root/'ci/recovered-dependencies.json').read_text())
for rel,spec in manifest.items():
    name=Path(rel).name
    candidate=src/name
    if not candidate.is_file(): raise SystemExit(f'missing recovered dependency: {candidate}')
    data=candidate.read_bytes(); got=hashlib.sha256(data).hexdigest()
    if len(data)!=spec['bytes'] or got!=spec['sha256']: raise SystemExit(f'integrity mismatch: {candidate}')
    dest=root/rel; dest.parent.mkdir(parents=True,exist_ok=True); shutil.copy2(candidate,dest)
    print(f'restored {rel} {len(data)} {got}')
PY
