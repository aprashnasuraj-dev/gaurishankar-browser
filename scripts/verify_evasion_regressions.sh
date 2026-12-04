#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT="$ROOT/build/evasion-regression"
KOTLINC=${KOTLINC:-/root/.sdkman/candidates/kotlin/current/bin/kotlinc}
KOTLIN=${KOTLIN:-/root/.sdkman/candidates/kotlin/current/bin/kotlin}
[[ -x "$KOTLINC" ]] || { echo "kotlinc not found: $KOTLINC" >&2; exit 2; }
[[ -x "$KOTLIN" ]] || { echo "kotlin runner not found: $KOTLIN" >&2; exit 2; }
rm -rf "$OUT"
mkdir -p "$OUT"
"$KOTLINC" \
  "$ROOT/app/src/main/java/com/gaurishankar/pantheon/ShieldModels.kt" \
  "$ROOT/app/src/main/java/com/gaurishankar/pantheon/proofshield/DecoderLevel.kt" \
  "$ROOT/app/src/main/java/com/gaurishankar/pantheon/proofshield/EvidenceModels.kt" \
  "$ROOT/app/src/main/java/com/gaurishankar/pantheon/proofshield/evasion/SequentialDriftDetector.kt" \
  "$ROOT/app/src/main/java/com/gaurishankar/pantheon/proofshield/evasion/EvasionFusionEngine.kt" \
  "$ROOT/verification/EvasionRegressionFixture.kt" \
  -include-runtime -d "$OUT/evasion-regression.jar"
"$KOTLIN" -classpath "$OUT/evasion-regression.jar" \
  com.gaurishankar.pantheon.proofshield.evasion.EvasionRegressionFixtureKt
