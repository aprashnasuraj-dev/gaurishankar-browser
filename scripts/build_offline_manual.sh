#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
source "$ROOT/../../activate.sh"
cd "$ROOT"

VARIANT=${1:-all}
APP_ID=com.gaurishankar.browser
NAMESPACE=com.gaurishankar.pantheon
VERSION_CODE=26
VERSION_NAME=5.1.0-proofshield-rebuild
BT="$ANDROID_SDK_ROOT/build-tools/35.0.0"
PLATFORM="$ANDROID_SDK_ROOT/platforms/android-35/android.jar"
GRADLE_LIB="$GRADLE_HOME/lib"
KOTLIN_STDLIB="$GRADLE_LIB/kotlin-stdlib-2.0.21.jar"
COROUTINES="app/libs/kotlinx-coroutines-core-jvm-1.6.4.jar"
GECKO_AAR="app/libs/geckoview-ceno-146.0.20251217121356.aar"
SNAKEYAML="app/libs/snakeyaml-engine-2.3.jar"
WORK="$ROOT/build/manual"
DIST="$ROOT/release-output"
rm -rf "$WORK"
mkdir -p "$WORK"/{aar,compiled-res,generated,java-classes,kotlin-classes,dex,assets,lib/arm64-v8a,manifests,apk} "$DIST"

unzip -q "$GECKO_AAR" -d "$WORK/aar/gecko"
cp -a app/src/main/assets/. "$WORK/assets/"
cp -a "$WORK/aar/gecko/assets/." "$WORK/assets/"
cp -a "$WORK/aar/gecko/jni/arm64-v8a/." "$WORK/lib/arm64-v8a/"

python3 - "$WORK/aar/gecko/AndroidManifest.xml" "$WORK/manifests/AndroidManifest.xml" <<'PY'
import copy, sys, xml.etree.ElementTree as ET
from pathlib import Path
ANDROID='http://schemas.android.com/apk/res/android'
TOOLS='http://schemas.android.com/tools'
ET.register_namespace('android',ANDROID)
app_path=Path('app/src/main/AndroidManifest.xml')
gecko_path=Path(sys.argv[1])
out_path=Path(sys.argv[2])
app=ET.parse(app_path); root=app.getroot()
root.set('package','com.gaurishankar.pantheon')
# Manifest merger semantics for tools:node="remove": remove those declarations entirely.
for parent in list(root.iter()):
    for child in list(parent):
        if child.attrib.get(f'{{{TOOLS}}}node') == 'remove': parent.remove(child)
for elem in root.iter():
    for key in list(elem.attrib):
        if key.startswith('{'+TOOLS+'}'):
            del elem.attrib[key]
    for key,val in list(elem.attrib.items()):
        elem.attrib[key]=val.replace('${applicationId}','com.gaurishankar.browser')
# Explicit SDK values for manual AAPT2 build.
uses=ET.Element('uses-sdk')
uses.set(f'{{{ANDROID}}}minSdkVersion','26')
uses.set(f'{{{ANDROID}}}targetSdkVersion','35')
root.insert(0,uses)
# Merge Gecko non-permission features and required child services.
gecko=ET.parse(gecko_path).getroot()
existing_features={(e.attrib.get(f'{{{ANDROID}}}name',''),e.attrib.get(f'{{{ANDROID}}}glEsVersion','')) for e in root.findall('uses-feature')}
insert_at=1
for feature in gecko.findall('uses-feature'):
    key=(feature.attrib.get(f'{{{ANDROID}}}name',''),feature.attrib.get(f'{{{ANDROID}}}glEsVersion',''))
    if key not in existing_features:
        root.insert(insert_at,copy.deepcopy(feature)); insert_at+=1
app_node=root.find('application'); gecko_app=gecko.find('application')
if app_node is None or gecko_app is None: raise SystemExit('application node missing')
zygote=gecko_app.attrib.get(f'{{{ANDROID}}}zygotePreloadName')
if zygote: app_node.set(f'{{{ANDROID}}}zygotePreloadName',zygote)
for child in list(gecko_app): app_node.append(copy.deepcopy(child))
out_path.parent.mkdir(parents=True,exist_ok=True)
app.write(out_path,encoding='utf-8',xml_declaration=True)
PY

python3 - "$WORK/manifests/AndroidManifest.xml" "$WORK/manifests/AndroidManifest-debug.xml" "$WORK/manifests/AndroidManifest-release.xml" <<'PY_VARIANTS'
import copy, sys, xml.etree.ElementTree as ET
ANDROID='http://schemas.android.com/apk/res/android'
ET.register_namespace('android',ANDROID)
source=ET.parse(sys.argv[1])
for kind, destination in [('debug', sys.argv[2]), ('release', sys.argv[3])]:
    root=copy.deepcopy(source.getroot())
    app=root.find('application')
    if app is None: raise SystemExit('application node missing')
    app.set(f'{{{ANDROID}}}debuggable', 'true' if kind == 'debug' else 'false')
    ET.ElementTree(root).write(destination,encoding='utf-8',xml_declaration=True)
PY_VARIANTS

"$BT/aapt2" compile --dir app/src/main/res -o "$WORK/compiled-res/app.zip"
"$BT/aapt2" compile --dir "$WORK/aar/gecko/res" -o "$WORK/compiled-res/gecko.zip"

link_resources() {
  local variant=$1 version_name=$2 java_args=()
  if [[ $variant == release ]]; then java_args=(--java "$WORK/generated"); fi
  "$BT/aapt2" link \
    -I "$PLATFORM" \
    --manifest "$WORK/manifests/AndroidManifest-$variant.xml" \
    --rename-manifest-package "$APP_ID" \
    "${java_args[@]}" \
    --min-sdk-version 26 --target-sdk-version 35 \
    --version-code "$VERSION_CODE" --version-name "$version_name" \
    --auto-add-overlay \
    -A "$WORK/assets" \
    -o "$WORK/apk/resources-$variant.apk" \
    "$WORK/compiled-res/app.zip" "$WORK/compiled-res/gecko.zip"
}
link_resources release "$VERSION_NAME"
link_resources debug "$VERSION_NAME-debug"

JAVA_SOURCES=$(find app/src/main/java -name '*.java' -print)
R_SOURCES=$(find "$WORK/generated" -name '*.java' -print)
javac --release 17 -encoding UTF-8 \
  -classpath "$PLATFORM:$WORK/aar/gecko/classes.jar:$SNAKEYAML" \
  -d "$WORK/java-classes" $JAVA_SOURCES $R_SOURCES

KOTLIN_CP="$PLATFORM:$WORK/java-classes:$WORK/aar/gecko/classes.jar:$SNAKEYAML:$COROUTINES:$KOTLIN_STDLIB"
COMPILER_CP=$(find "$GRADLE_LIB" -maxdepth 1 -name '*.jar' -printf '%p:' | sed 's/:$//')
mapfile -t KOTLIN_SOURCES < <(find app/src/main/java app/src/prime/java -name '*.kt' -print | sort)
java -Xmx2g -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 17 \
  -classpath "$KOTLIN_CP" \
  -d "$WORK/kotlin-classes" "${KOTLIN_SOURCES[@]}"

jar --create --file "$WORK/app-classes.jar" -C "$WORK/java-classes" . -C "$WORK/kotlin-classes" .
"$BT/d8" --release --min-api 26 --lib "$PLATFORM" --output "$WORK/dex" \
  "$WORK/app-classes.jar" "$WORK/aar/gecko/classes.jar" "$SNAKEYAML" "$COROUTINES" "$KOTLIN_STDLIB"

build_variant() {
  local variant=$1 outbase
  outbase="$WORK/apk/$variant"
  mkdir -p "$outbase/stage/lib/arm64-v8a"
  cp "$WORK/apk/resources-$variant.apk" "$outbase/unsigned.apk"
  cp "$WORK/dex"/classes*.dex "$outbase/stage/"
  cp -a "$WORK/lib/arm64-v8a/." "$outbase/stage/lib/arm64-v8a/"
  (cd "$outbase/stage" && zip -q -0 -r "$outbase/unsigned.apk" classes*.dex lib)
  "$BT/zipalign" -P 16 -f 4 "$outbase/unsigned.apk" "$outbase/aligned.apk"
  local ks alias pass final
  if [[ $variant == debug ]]; then
    ks="$PANTHEON_PORTABLE_ROOT/toolkit/keystores/debug.keystore"; alias=androiddebugkey; pass=android
    final="$DIST/Gaurishankar_Pantheon_v5.1.0_ProofShield_Rebuild-debug.apk"
  else
    ks="$PANTHEON_PORTABLE_ROOT/toolkit/keystores/sample-release.jks"; alias=pantheon; pass=toolkit123
    # Discover alias if sample key differs.
    alias=$(keytool -list -keystore "$ks" -storepass "$pass" 2>/dev/null | awk -F, '/PrivateKeyEntry/{print $1; exit}' | xargs)
    final="$DIST/Gaurishankar_Pantheon_v5.1.0_ProofShield_Rebuild.apk"
  fi
  "$BT/apksigner" sign --ks "$ks" --ks-pass "pass:$pass" --ks-key-alias "$alias" --key-pass "pass:$pass" \
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --out "$final" "$outbase/aligned.apk"
  "$BT/apksigner" verify --verbose --print-certs "$final" > "$final.verify.txt"
  "$BT/zipalign" -c -P 16 -v 4 "$final" > "$final.align.txt"
  "$BT/aapt" dump badging "$final" > "$final.badging.txt"
  sha256sum "$final" > "$final.sha256"
  echo "$final"
}

case "$VARIANT" in
  debug) build_variant debug ;;
  release) build_variant release ;;
  all) build_variant debug; build_variant release ;;
  *) echo "Usage: $0 [debug|release|all]" >&2; exit 2 ;;
esac
