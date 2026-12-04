#!/usr/bin/env bash
set -euo pipefail
APK="${1:?Usage: audit-apk.sh path/to/app.apk [versionCode] [versionName]}"
EXPECTED_VERSION_CODE="${2:-26}"
EXPECTED_VERSION_NAME="${3:-5.1.0-proofshield-rebuild}"
: "${ANDROID_SDK_ROOT:?ANDROID_SDK_ROOT is required}"
BT="$ANDROID_SDK_ROOT/build-tools/35.0.0"
AAPT2="$BT/aapt2"
APKSIGNER="$BT/apksigner"
ZIPALIGN="$BT/zipalign"
for tool in "$AAPT2" "$APKSIGNER" "$ZIPALIGN"; do [[ -x "$tool" ]] || { echo "Missing $tool" >&2; exit 30; }; done
[[ -f "$APK" ]] || { echo "APK not found: $APK" >&2; exit 31; }

size=$(stat -c %s "$APK")
(( size >= 80 * 1024 * 1024 )) || { echo "FAIL: APK is too small for GeckoView: $size bytes" >&2; exit 32; }
unzip -tq "$APK" >/dev/null
"$ZIPALIGN" -c -P 16 -v 4 "$APK" >/dev/null
sig=$($APKSIGNER verify --verbose --print-certs "$APK")
grep -q 'Verified using v2 scheme.*true' <<<"$sig" || { echo "FAIL: APK v2 signature absent" >&2; exit 33; }
grep -q 'Verified using v3 scheme.*true' <<<"$sig" || { echo "FAIL: APK v3 signature absent" >&2; exit 34; }

badging=$($AAPT2 dump badging "$APK")
grep -q "package: name='com.gaurishankar.browser'" <<<"$badging" || { echo "FAIL: package identity" >&2; exit 35; }
grep -q "versionCode='$EXPECTED_VERSION_CODE'" <<<"$badging" || { echo "FAIL: version code (expected $EXPECTED_VERSION_CODE)" >&2; exit 36; }
grep -q "versionName='$EXPECTED_VERSION_NAME'" <<<"$badging" || { echo "FAIL: version name (expected $EXPECTED_VERSION_NAME)" >&2; exit 37; }
grep -Eq "(sdkVersion|minSdkVersion):'26'" <<<"$badging" || { echo "FAIL: min SDK" >&2; exit 38; }
grep -q "targetSdkVersion:'35'" <<<"$badging" || { echo "FAIL: target SDK" >&2; exit 39; }
grep -q "launchable-activity: name='com.gaurishankar.pantheon.SplashActivity'" <<<"$badging" || { echo "FAIL: SplashActivity launcher" >&2; exit 40; }

python3 - "$APK" <<'PY'
import hashlib, struct, sys, zipfile
p=sys.argv[1]
with zipfile.ZipFile(p) as z:
    names=z.namelist()
    assert len(names)==len(set(names)), 'duplicate ZIP entries'
    assert 'resources.arsc' in names, 'resources.arsc absent'
    info=z.getinfo('resources.arsc')
    assert info.compress_type == zipfile.ZIP_STORED, 'resources.arsc must be uncompressed'
    with open(p,'rb') as f:
        f.seek(info.header_offset)
        h=f.read(30)
        name_len, extra_len=struct.unpack_from('<HH',h,26)
        offset=info.header_offset+30+name_len+extra_len
    assert offset % 4 == 0, f'resources.arsc offset is not 4-byte aligned: {offset}'
    sos=[n for n in names if n.startswith('lib/') and n.endswith('.so')]
    arm=[n for n in sos if n.startswith('lib/arm64-v8a/')]
    assert len(arm)==11, f'expected 11 arm64 Gecko libraries, got {len(arm)}'
    assert len(sos)==len(arm), 'unexpected non-arm64 native libraries'
    assert not any(n.startswith('META-INF/') and n.endswith(('.RSA','.DSA','.EC')) for n in names), 'legacy JAR signer present'
    dex=z.read('classes.dex')
    assert dex[:8].startswith(b'dex\n'), 'invalid DEX magic'
    file_size=struct.unpack_from('<I',dex,32)[0]
    assert file_size==len(dex), 'DEX file size header mismatch'
    sha=hashlib.sha1(dex[32:]).digest()
    assert sha==dex[12:32], 'DEX SHA-1 mismatch'
    import zlib
    ad=zlib.adler32(dex[12:]) & 0xffffffff
    assert ad==struct.unpack_from('<I',dex,8)[0], 'DEX Adler-32 mismatch'
    payload=b''.join(z.read(n) for n in names if n.endswith(('.dex','.jar')))
    assert b'java/beans' not in payload and b'java.beans' not in payload, 'java.beans found'
print('PY_APK_AUDIT PASS')
PY

permissions=$(grep -o "uses-permission: name='[^']*'" <<<"$badging" | sort -u)
count=$(grep -c '^uses-permission:' <<<"$permissions" || true)
[[ "$count" -eq 2 ]] || { echo "FAIL: expected exactly two permissions, got $count" >&2; echo "$permissions"; exit 41; }
grep -q 'android.permission.INTERNET' <<<"$permissions"
grep -q 'android.permission.ACCESS_NETWORK_STATE' <<<"$permissions"

xml=$($AAPT2 dump xmltree "$APK" --file AndroidManifest.xml)
launcher_count=$(grep -c 'android.intent.category.LAUNCHER' <<<"$xml" || true)
[[ "$launcher_count" -eq 1 ]] || { echo "FAIL: expected one launcher category, got $launcher_count" >&2; exit 42; }
! grep -q 'E: activity-alias' <<<"$xml" || { echo "FAIL: activity-alias present" >&2; exit 43; }
grep -q 'android:extractNativeLibs.*0xffffffff' <<<"$xml" || grep -q 'android:extractNativeLibs.*true' <<<"$xml" || { echo "FAIL: extractNativeLibs=true not found" >&2; exit 44; }

sha256sum "$APK"
echo "APK_AUDIT PASS size=$size"
