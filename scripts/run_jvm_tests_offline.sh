#!/usr/bin/env bash
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
mkdir -p "$ROOT/build"
LOCK_FILE="$ROOT/build/.jvm-tests.lock"
exec 9>"$LOCK_FILE"
if ! flock -n 9; then
  echo "Another Pantheon JVM validation run is active; refusing to race on shared outputs." >&2
  exit 75
fi
TOOLKIT_ROOT=${PANTHEON_TOOLKIT_ROOT:-/home/workdir/Pantheon-Portable-Android-Build-Kit}
source "$TOOLKIT_ROOT/activate.sh" >/dev/null
cd "$ROOT"

WORK="$ROOT/build/jvm-tests"
AAR_DIR="$WORK/aar/gecko"
GENERATED="$WORK/generated"
JAVA_CLASSES="$WORK/java-classes"
MAIN_CLASSES="$WORK/main-classes"
TEST_CLASSES="$WORK/test-classes"
PLATFORM="$ANDROID_SDK_ROOT/platforms/android-35/android.jar"
BT="$ANDROID_SDK_ROOT/build-tools/35.0.0"
GRADLE_LIB="$GRADLE_HOME/lib"
KOTLIN_STDLIB="$GRADLE_LIB/kotlin-stdlib-2.0.21.jar"
COROUTINES="$ROOT/app/libs/kotlinx-coroutines-core-jvm-1.6.4.jar"
GECKO_AAR="$ROOT/app/libs/geckoview-ceno-146.0.20251217121356.aar"
SNAKEYAML="$ROOT/app/libs/snakeyaml-engine-2.3.jar"
JUNIT="$ROOT/app/libs/junit-4.13.2.jar"
HAMCREST="$ROOT/app/libs/hamcrest-core-1.3.jar"

rm -rf "$WORK"
mkdir -p "$AAR_DIR" "$GENERATED" "$JAVA_CLASSES" "$MAIN_CLASSES" "$TEST_CLASSES" "$WORK/res"
unzip -q "$GECKO_AAR" -d "$AAR_DIR"

"$BT/aapt2" compile --dir app/src/main/res -o "$WORK/res/app.zip"
"$BT/aapt2" compile --dir "$AAR_DIR/res" -o "$WORK/res/gecko.zip"

python3 - "$AAR_DIR/AndroidManifest.xml" "$WORK/AndroidManifest.xml" <<'PY'
import copy, sys, xml.etree.ElementTree as ET
from pathlib import Path
ANDROID='http://schemas.android.com/apk/res/android'
TOOLS='http://schemas.android.com/tools'
ET.register_namespace('android',ANDROID)
root=ET.parse('app/src/main/AndroidManifest.xml').getroot()
root.set('package','com.gaurishankar.pantheon')
for parent in list(root.iter()):
    for child in list(parent):
        if child.attrib.get(f'{{{TOOLS}}}node') == 'remove': parent.remove(child)
for elem in root.iter():
    for key in list(elem.attrib):
        if key.startswith('{'+TOOLS+'}'): del elem.attrib[key]
    for key,val in list(elem.attrib.items()):
        elem.attrib[key]=val.replace('${applicationId}','com.gaurishankar.pantheon')
uses=ET.Element('uses-sdk')
uses.set(f'{{{ANDROID}}}minSdkVersion','26')
uses.set(f'{{{ANDROID}}}targetSdkVersion','35')
root.insert(0,uses)
gecko=ET.parse(sys.argv[1]).getroot()
app_node=root.find('application'); gecko_app=gecko.find('application')
if app_node is None or gecko_app is None: raise SystemExit('application node missing')
zygote=gecko_app.attrib.get(f'{{{ANDROID}}}zygotePreloadName')
if zygote: app_node.set(f'{{{ANDROID}}}zygotePreloadName',zygote)
for child in list(gecko_app): app_node.append(copy.deepcopy(child))
ET.ElementTree(root).write(sys.argv[2],encoding='utf-8',xml_declaration=True)
PY

"$BT/aapt2" link \
  -I "$PLATFORM" \
  --manifest "$WORK/AndroidManifest.xml" \
  --java "$GENERATED" \
  --min-sdk-version 26 --target-sdk-version 35 \
  --version-code 26 --version-name 5.1.0-proofshield-rebuild-test \
  --auto-add-overlay \
  -o "$WORK/resources.apk" \
  "$WORK/res/app.zip" "$WORK/res/gecko.zip"

mapfile -t JAVA_SOURCES < <(find app/src/main/java -name '*.java' -print | sort)
mapfile -t R_SOURCES < <(find "$GENERATED" -name '*.java' -print | sort)
javac --release 17 -encoding UTF-8 \
  -classpath "$PLATFORM:$AAR_DIR/classes.jar:$SNAKEYAML" \
  -d "$JAVA_CLASSES" "${JAVA_SOURCES[@]}" "${R_SOURCES[@]}"

COMPILER_CP=$(find "$GRADLE_LIB" -maxdepth 1 -name '*.jar' -printf '%p:' | sed 's/:$//')
MAIN_CP="$PLATFORM:$JAVA_CLASSES:$AAR_DIR/classes.jar:$SNAKEYAML:$COROUTINES:$KOTLIN_STDLIB"
mapfile -t MAIN_SOURCES < <(find app/src/main/java app/src/prime/java -name '*.kt' -print | sort)
java -Xmx2g -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 17 \
  -classpath "$MAIN_CP" \
  -d "$MAIN_CLASSES" "${MAIN_SOURCES[@]}"

TEST_CP="$MAIN_CP:$MAIN_CLASSES:$JUNIT:$HAMCREST"
mapfile -t TEST_SOURCES < <(find app/src/test -name '*.kt' -print | sort)
java -Xmx1g -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 17 \
  -Xfriend-paths="$MAIN_CLASSES" \
  -classpath "$TEST_CP" \
  -d "$TEST_CLASSES" "${TEST_SOURCES[@]}"

RUNTIME_CP="$TEST_CLASSES:$MAIN_CLASSES:$JAVA_CLASSES:$AAR_DIR/classes.jar:$PLATFORM:$SNAKEYAML:$COROUTINES:$KOTLIN_STDLIB:$JUNIT:$HAMCREST"
exec java -Xmx1g -cp "$RUNTIME_CP" org.junit.runner.JUnitCore \
  com.gaurishankar.pantheon.CanonicalEventContractUnitTest \
  com.gaurishankar.pantheon.FinancialObservationClassifierUnitTest \
  com.gaurishankar.pantheon.ProviderAdaptiveLearnerUnitTest \
  com.gaurishankar.pantheon.ProviderAdaptiveExportUnitTest \
  com.gaurishankar.pantheon.ProviderSemanticLearnerUnitTest \
  com.gaurishankar.pantheon.ShieldEventSanitizerUnitTest \
  com.gaurishankar.pantheon.FourCoreUnitTest \
  com.gaurishankar.pantheon.PantheonUnitTest \
  com.gaurishankar.pantheon.ProofShieldFusionUnitTest
