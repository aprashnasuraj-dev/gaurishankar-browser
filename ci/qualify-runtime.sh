#!/usr/bin/env bash
# Trusted, dedicated device only; invoked on specifically labeled self-hosted runners.
set -euo pipefail
root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
apk=${1:?APK required}; report=${2:?Report directory required}
: "${GITHUB_SHA:?}" "${GITHUB_RUN_ID:?}" "${GITHUB_RUN_ATTEMPT:?}" "${EXPECTED_PAGE_SIZE:?}" "${ANDROID_SERIAL:?}"
[[ "$EXPECTED_PAGE_SIZE" == 4096 || "$EXPECTED_PAGE_SIZE" == 16384 ]]
[[ ${DEDICATED_TEST_DEVICE:-} == yes && ${ALLOW_RELEASE_RUNTIME:-} == yes ]]
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}; : "${sdk:?}"
# Only uninstall after runtime-smoke confirmed that it installed a fresh app and passed.
bash "$root/ci/runtime-smoke.sh" "$apk" "$report"
pkg=$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" "$report/badging.txt")
[[ "$pkg" == com.gaurishankar.browser ]]
timeout 120 "$sdk/platform-tools/adb" -s "$ANDROID_SERIAL" uninstall "$pkg" | tr -d '\r' > "$report/cleanup.txt"
grep -qx Success "$report/cleanup.txt"
python3 - "$apk" "$report" <<'PY'
import hashlib,json,os,sys
from pathlib import Path
apk,folder=map(Path,sys.argv[1:]); env=os.environ
def sha(p):
    with p.open('rb') as f: return hashlib.file_digest(f,'sha256').hexdigest()
names=('signature.txt','badging.txt','zipalign.txt','native.json','device.txt','apk.sha256','install.txt','launch.txt','foreground.txt','crash.txt','result.txt','cleanup.txt')
data={'schema':1,'commit':env['GITHUB_SHA'],'run_id':env['GITHUB_RUN_ID'],'run_attempt':env['GITHUB_RUN_ATTEMPT'],'apk_sha256':sha(apk),'page_size':int(env['EXPECTED_PAGE_SIZE']),'device_id_sha256':hashlib.sha256(env['ANDROID_SERIAL'].encode()).hexdigest(),'result':'PASS','scope':'install-launch-smoke','report_sha256':{n:sha(folder/n) for n in names}}
(folder/'evidence.json').write_text(json.dumps(data,indent=2)+'\n')
PY
