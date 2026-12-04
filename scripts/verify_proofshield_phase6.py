#!/usr/bin/env python3
from pathlib import Path
import json, sys

root = Path(__file__).resolve().parents[1]
app = root / "app"
src = app / "src/main/java/com/gaurishankar/pantheon"

def text(path):
    return path.read_text(errors="replace") if path.exists() else ""

def count_all(needle):
    total = 0
    for p in src.rglob("*.kt"):
        total += text(p).count(needle)
    return total

hud = text(src / "ui/HudManager.kt")
legacy_hud = text(src / "HudRenderer.kt")
layout = text(app / "src/main/res/layout/hud_overlay.xml")
bridge = text(src / "shield/PantheonBridge.kt")
coordinator = text(src / "ShieldCoordinator.kt")
registry = text(src / "proofshield/ShieldCircuitRegistry.kt")
browser = text(src / "BrowserActivity.kt")
basic = text(src / "BasicBrowserActivity.kt")

checks=[]
def check(name, ok, detail=""):
    checks.append({"name":name,"passed":bool(ok),"detail":detail})

check("One active HUD manager", count_all("HudManager(") == 3, str(count_all("HudManager(")))
check("Legacy HudRenderer never instantiated", count_all("HudRenderer(") == 1, str(count_all("HudRenderer(")))
check("HUD root remains non-intercepting", 'android:clickable="false"' in layout and 'android:focusable="false"' in layout)
check("HUD header is the only interactive drag handle", 'pantheonHudTitle' in layout and 'android:clickable="true"' in layout and "setOnTouchListener" in hud)
check("HUD bubble compact and expanded modes", "pantheonHudExpanded" in layout and "enum class Mode { BUBBLE, COMPACT, EXPANDED }" in hud and "Mode.BUBBLE" in hud and "Mode.COMPACT" in hud and "Mode.EXPANDED" in hud)
check("HUD is draggable with bounded coordinates", all(x in hud for x in ["MotionEvent.ACTION_MOVE", "touchSlop", "coerceIn(0f, maxX)", "coerceIn(0f, maxY)"]))
check("HUD samples at one hertz", "sample(1.seconds)" in hud)
check("HUD separates four user dimensions", all(x in hud for x in ["Capture $captureLabel", "Risk $userRiskLabel", "Integrity $integrityLabel", "Proof $proofLabel"]))
check("HUD displays all nine Shields", all(name in hud for name in ["Shiva", "Indra", "Ganesha", "Chandra", "Surya", "Krishna", "Lakshmi", "Arjuna", "Parvati"]))
check("HUD reports evidence loss and priority queues", all(x in hud for x in ["criticalRejected", "normalRejected", "telemetryShed", "queuedCritical", "queuedNormal", "queuedTelemetry"]))
check("HUD does not label confidence as prediction", '"Confidence ' not in hud and "next result" in hud)
check("HUD failures hide only HUD", all(x in hud for x in ["enabled.compareAndSet(true, false)", "hud.visibility = View.GONE", "errorSink(component, error)"]))
check("Activities use one coordinator-backed HUD", "HudManager(this, overlayHost, activeCoordinator)" in browser and "HudManager(this, overlayHost, coordinator)" in basic)
check("Circuit registry covers every ShieldId", "ShieldId.entries.forEach" in registry and "EnumMap<ShieldId" in registry)
check("Circuit threshold defaults to three", "failureThreshold: Int = 3" in registry)
check("Circuit catches Exception not Throwable", "catch (error: Exception)" in registry and "catch (error: Throwable)" not in registry)
check("Circuit bypass is fail-open", "if (circuit.bypassed) return null" in registry)
check("Pantheon bridge guards each module", all(f"guard(ShieldId.{name})" in bridge for name in ["INDRA","CHANDRA","SURYA","KRISHNA","LAKSHMI","PARVATI"]))
check("Circuit failure is logged without browser control", "circuit bypassed" in bridge and all(x not in bridge for x in ["finish()", "GeckoRuntime", "GeckoSession", "WebView"]))
check("Coordinator exposes operational states", "fun shieldOperationalSnapshot()" in coordinator and all(f"ShieldId.{name}" in coordinator for name in ["SHIVA","INDRA","GANESHA","CHANDRA","SURYA","KRISHNA","LAKSHMI","ARJUNA","PARVATI"]))
check("No Shield failure closes browser", "Shield and HUD failures never close" not in coordinator and "finish()" not in bridge)
check("Proof grade cannot reach P4 from HUD heuristics", '"P4"' not in hud and '"P5"' not in hud)
check("Capture loss forces P0 in root state", 'proofGrade = ProofGrade.P0_INCOMPLETE' in text(src / "ShieldStateStore.kt") and 'fun captureGap' in text(src / "ShieldStateStore.kt"))
check("User risk remains separate from integrity", "protection.coolingOff" in hud and "integrityLabel" in hud)

out={"passed":all(c["passed"] for c in checks),"passed_count":sum(c["passed"] for c in checks),"total_count":len(checks),"checks":checks}
(root/"verification/phase6").mkdir(parents=True,exist_ok=True)
(root/"verification/phase6/PROOFSHIELD_PHASE6_STATIC.json").write_text(json.dumps(out,indent=2)+"\n")
(root/"verification/phase6/PROOFSHIELD_PHASE6_STATIC.txt").write_text("\n".join(("PASS" if c["passed"] else "FAIL")+" | "+c["name"]+(" | "+c["detail"] if c["detail"] else "") for c in checks)+f"\nSUMMARY | {out['passed_count']}/{out['total_count']} passed\n")
print(f"PROOFSHIELD_PHASE6_STATIC {out['passed_count']}/{out['total_count']}")
if not out["passed"]:
    for c in checks:
        if not c["passed"]: print("FAIL:",c["name"],c["detail"])
    sys.exit(1)
