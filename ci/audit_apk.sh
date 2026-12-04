#!/usr/bin/env bash
set -euo pipefail
APK=${1:?Usage: audit_apk.sh APK}
SDK_ROOT=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
BT="$SDK_ROOT/build-tools/35.0.0"
for tool in aapt2 apksigner zipalign; do
  test -x "$BT/$tool" || { echo "Missing $BT/$tool" >&2; exit 2; }
done
unzip -tq "$APK"
"$BT/apksigner" verify --verbose --print-certs "$APK"
"$BT/zipalign" -c -P 16 -v 4 "$APK"
"$BT/aapt2" dump badging "$APK" | tee release-output/aapt2-badging.txt
python3 - "$APK" <<'PY'
import sys, zipfile, os, hashlib, struct, zlib
apk=sys.argv[1]
size=os.path.getsize(apk)
if size < 75_000_000:
    raise SystemExit(f"APK too small for bundled GeckoView: {size}")
with zipfile.ZipFile(apk) as z:
    names=z.namelist()
    libs=[n for n in names if n.startswith('lib/arm64-v8a/') and n.endswith('.so')]
    if len(libs) != 11:
        raise SystemExit(f"Expected 11 arm64 Gecko/native libraries, found {len(libs)}")
    if 'resources.arsc' not in names:
        raise SystemExit('resources.arsc missing')
    aliases=[]
    for n in names:
        if n.startswith('classes') and n.endswith('.dex'):
            b=z.read(n)
            if b[:8] not in (b'dex\n035\0',b'dex\n037\0',b'dex\n038\0',b'dex\n039\0',b'dex\n040\0',b'dex\n041\0'):
                raise SystemExit(f'Bad DEX magic: {n}')
            if struct.unpack_from('<I',b,32)[0] != len(b):
                raise SystemExit(f'Bad DEX file size header: {n}')
            if zlib.adler32(b[12:]) & 0xffffffff != struct.unpack_from('<I',b,8)[0]:
                raise SystemExit(f'Bad DEX Adler32: {n}')
print(f'APK size PASS: {size}')
print(f'arm64 libraries PASS: {len(libs)}')
h=hashlib.sha256(open(apk,'rb').read()).hexdigest()
print('SHA256',h)
open('release-output/APK_SHA256.txt','w').write(f'{h}  {os.path.basename(apk)}\n')
PY
