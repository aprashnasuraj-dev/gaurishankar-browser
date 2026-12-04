#!/usr/bin/env python3
from pathlib import Path
import json, sys, zipfile

root=Path(__file__).resolve().parents[1]
app=root/'app'
def text(p): return p.read_text(errors='replace') if p.exists() else ''
def check(name, ok, detail=''): checks.append({'name':name,'passed':bool(ok),'detail':detail})
checks=[]
build=text(app/'build.gradle.kts')
manifest=text(app/'src/main/AndroidManifest.xml')
props=text(root/'gradle.properties')
release=text(root/'scripts/release/build-final-apk.sh')
audit=text(root/'scripts/release/audit-apk.sh')
strings=text(app/'src/main/res/values/strings.xml')

check('Production namespace', 'namespace = "com.gaurishankar.pantheon"' in build)
check('Production application ID', 'applicationId = "com.gaurishankar.browser"' in build)
check('Revision version code 26', 'versionCode = 26' in build)
check('Revision version name', 'versionName = "5.1.0-proofshield-rebuild"' in build)
check('SDK contract consistently aligned to min 26 and API 35', all(x in build for x in ['compileSdk = 35','minSdk = 26','targetSdk = 35']) and 'compileSdk = 36' not in build)
check('Build Tools 35.0.0', 'buildToolsVersion = "35.0.0"' in build)
check('arm64 only', 'abiFilters += "arm64-v8a"' in build)
check('Release not minified', 'release {' in build and 'isMinifyEnabled = false' in build)
check('Release resources not shrunk', 'isShrinkResources = false' in build)
check('Legacy Gecko packaging retained', 'jniLibs.useLegacyPackaging = true' in build)
check('Gecko AAR retained', 'geckoview-ceno-146.0.20251217121356.aar' in build and (app/'libs/geckoview-ceno-146.0.20251217121356.aar').stat().st_size > 70_000_000)
check('extractNativeLibs true', 'android:extractNativeLibs="true"' in manifest)
check('One real SplashActivity launcher', manifest.count('android.intent.category.LAUNCHER') == 1 and '.SplashActivity' in manifest)
check('No activity alias', '<activity-alias' not in manifest)
check('Only network permissions requested', manifest.count('<uses-permission android:name="android.permission.INTERNET"') == 1 and manifest.count('<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE"') == 1 and all(x not in manifest for x in ['CAMERA','RECORD_AUDIO','ACCESS_FINE_LOCATION']))
check('Cleartext globally disabled', 'android:usesCleartextTraffic="false"' in manifest and 'MIXED_CONTENT_ALWAYS_ALLOW' not in ''.join(text(p) for p in (app/'src/main/java').rglob('*.kt')))
check('Final app label', 'Gaurishankar Pantheon ProofShield' in strings)
check('Gradle heap 2 GiB', 'org.gradle.jvmargs=-Xmx2g' in props)
check('Gradle workers one', 'org.gradle.workers.max=1' in props and 'org.gradle.parallel=false' in props)
check('Offline release build enforced', './gradlew --offline --no-daemon --max-workers=1 clean testReleaseUnitTest assembleRelease' in release)
check('Disk gate 2 GiB', '2 * 1024 * 1024' in release)
check('Unsigned Gradle APK required', "*-unsigned.apk" in release)
check('zipalign precedes signing', release.find('"$ZIPALIGN" -P 16') < release.find('"$APKSIGNER" sign'))
check('APK v1 disabled', '--v1-signing-enabled false' in release)
check('APK v2 and v3 enabled', '--v2-signing-enabled true' in release and '--v3-signing-enabled true' in release)
check('No APK modification after signing', '# Immutable after signing' in release and release.find('"$APKSIGNER" sign') < release.find('audit-apk.sh') < release.find('sha256sum'))
check('Private signing inputs external', all(x in release for x in ['PANTHEON_RELEASE_KEYSTORE','PANTHEON_RELEASE_KEY_ALIAS','PANTHEON_RELEASE_STORE_PASSWORD','PANTHEON_RELEASE_KEY_PASSWORD']))
check('Final artifact name exact', 'Gaurishankar_Pantheon_v5.1.0_ProofShield_Rebuild.apk' in release)
check('APK audit checks minimum 80 MiB', '80 * 1024 * 1024' in audit)
check('APK audit verifies ZIP and alignment', 'unzip -tq' in audit and 'zipalign' in audit and '-P 16' in audit)
check('APK audit verifies v2/v3', 'Verified using v2 scheme' in audit and 'Verified using v3 scheme' in audit)
check('APK audit verifies package identity', 'com.gaurishankar.browser' in audit and 'EXPECTED_VERSION_CODE' in audit and 'EXPECTED_VERSION_NAME' in audit)
check('APK audit verifies one launcher/no alias', 'launcher_count' in audit and 'activity-alias' in audit)
check('APK audit verifies resources.arsc mapping', "resources.arsc must be uncompressed" in audit and 'offset % 4 == 0' in audit)
check('APK audit verifies 11 arm64 libraries', 'expected 11 arm64 Gecko libraries' in audit and 'unexpected non-arm64' in audit)
check('APK audit verifies DEX integrity', 'DEX SHA-1 mismatch' in audit and 'DEX Adler-32 mismatch' in audit)
check('APK audit rejects java.beans', 'java.beans found' in audit)
check('APK audit enforces exactly two permissions', 'expected exactly two permissions' in audit)
check('No direct APK patching in release pipeline', all(x not in release for x in ['resources.arsc', 'AndroidManifest.xml', 'zipfile', 'apktool']))

out={'passed':all(c['passed'] for c in checks),'passed_count':sum(c['passed'] for c in checks),'total_count':len(checks),'checks':checks}
(root/'verification/phase7').mkdir(parents=True,exist_ok=True)
(root/'verification/phase7/PROOFSHIELD_PHASE7_SOURCE_STATIC.json').write_text(json.dumps(out,indent=2)+'\n')
(root/'verification/phase7/PROOFSHIELD_PHASE7_SOURCE_STATIC.txt').write_text('\n'.join(('PASS' if c['passed'] else 'FAIL')+' | '+c['name']+(' | '+c['detail'] if c['detail'] else '') for c in checks)+f"\nSUMMARY | {out['passed_count']}/{out['total_count']} passed\n")
print(f"PROOFSHIELD_PHASE7_SOURCE_STATIC {out['passed_count']}/{out['total_count']}")
if not out['passed']:
    for c in checks:
        if not c['passed']: print('FAIL:',c['name'],c['detail'])
    sys.exit(1)
