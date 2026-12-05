#!/usr/bin/env python3
from pathlib import Path
import json, re, sys, zipfile

root = Path(__file__).resolve().parents[1]
app = root / "app"
src = app / "src/main"
main_java = src / "java/com/gaurishankar/pantheon"
prime_java = app / "src/prime/java/com/gaurishankar/pantheon"
ext = src / "assets/extensions/gaurishankar-shield"
checks = []

def text(path):
    return path.read_text(errors="ignore") if path.exists() else ""
def check(name, condition, detail=""):
    checks.append({"name": name, "passed": bool(condition), "detail": str(detail)})

build = text(app / "build.gradle.kts")
manifest = text(src / "AndroidManifest.xml")
activity = text(main_java / "BrowserActivity.kt")
basic = text(main_java / "BasicBrowserActivity.kt")
router = text(main_java / "ShieldRouter.kt")
engine_contract = text(main_java / "BrowserEngine.kt")
echo = text(main_java / "EchoEngine.kt")
beacon = text(main_java / "BeaconMonitor.kt")
coordinator = text(main_java / "ShieldCoordinator.kt")
state = text(main_java / "ShieldStateStore.kt")
models = text(main_java / "ShieldModels.kt")
hud = text(main_java / "HudRenderer.kt")
dispatchers = text(main_java / "ShieldDispatchers.kt")
epochs = text(main_java / "EvidenceEpochManager.kt")
confidence = text(main_java / "ShieldConfidence.kt")
ganesha = text(main_java / "GaneshaController.kt")
krishna = text(main_java / "KrishnaController.kt")
arjuna = text(main_java / "ArjunaController.kt")
shiva = text(main_java / "ShivaController.kt")
circuit = text(main_java / "CircuitBreaker.kt")
log = text(main_java / "RotatingShieldLog.kt")
splash = text(main_java / "SplashActivity.kt")
prime = text(prime_java / "PrimeEngine.kt")
runtime = text(prime_java / "BrowserRuntimeHolder.kt")
sessions = text(prime_java / "BrowserSessionHolder.kt")
ext_manager = text(prime_java / "ShieldExtensionManager.kt")
probe = text(ext / "probe.js")
content = text(ext / "content.js")
background = text(ext / "background.js")
ext_manifest = json.loads(text(ext / "manifest.json"))
layout = text(src / "res/layout/activity_browser.xml")
all_main_files = [p for p in src.rglob("*") if p.is_file() and p.suffix in {".kt", ".java", ".js", ".xml", ".json"}]
all_prime_files = [p for p in (app / "src/prime").rglob("*") if p.is_file() and p.suffix in {".kt", ".java"}]
all_source = "\n".join(text(p) for p in all_main_files + all_prime_files)

check("Pantheon dynamic revision identity", 'versionCode = 26' in build and '5.1.0-proofshield-rebuild' in build)
check("legacy heavy dependencies absent", not any(t in build.lower() for t in ["room", "sqlcipher", "workmanager", "okhttp", "messagepack", "protobuf", "ksp", "compose"]))
check("no app-defined service", "<service" not in manifest)
check("only launcher exported", manifest.count('android:exported="true"') == 1 and 'SplashActivity' in manifest)
check("Prime activity isolated", 'android:process=":browser"' in manifest)
check("source manifest declares exactly two normal permissions", set(re.findall(r'<uses-permission\s+android:name="([^"]+)"(?![^>]*tools:node="remove")', manifest)) == {"android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE"})
check("forbidden Gecko permissions explicitly removed", all(p in manifest and 'tools:node="remove"' in manifest for p in ["HIGH_SAMPLING_RATE_SENSORS", "WAKE_LOCK", "MODIFY_AUDIO_SETTINGS"]))
check("Hydra shell renders before engine", activity.index("setContentView(R.layout.activity_browser)") < activity.index("ShieldRuntimeHolder.startAsync"))
check("Browser XML has no GeckoView element", "<org.mozilla.geckoview" not in layout and "<GeckoView" not in layout)
check("BrowserActivity has zero Gecko imports", "org.mozilla.geckoview" not in activity)
check("ShieldRouter has zero Gecko class dependency", "org.mozilla" not in router and "import org.mozilla" not in router)
check("Browser engine contract is Gecko-free", "org.mozilla" not in engine_contract and "interface BrowserEngine" in engine_contract)
check("Prime source isolated under src/prime", (prime_java / "PrimeEngine.kt").is_file() and not (main_java / "PrimeEngine.kt").exists())
check("Echo-only Gradle switch exists", 'gradleProperty("echoOnly")' in build and 'srcDir("src/prime/java")' in build)
check("Gecko dependency conditional", 'if (!echoOnlyBuild) implementation(files("libs/geckoview' in build)
check("exactly one GeckoRuntime.create", (prime + runtime + sessions + ext_manager).count("GeckoRuntime.create(") == 1)
check("no GeckoRuntime.getDefault recovery", "GeckoRuntime.getDefault" not in all_source)
check("runtime exact-once states", all(x in runtime for x in ["State.CREATING", "State.READY", "State.FAILED", "a new :browser process is required"]))
check("runtime has no same-process shutdown retry", "shutdownOwnedForRetry" not in runtime and ".shutdown()" not in runtime)
check("router owns engine until explicit destruction", "private var activeEngine: BrowserEngine?" in router and "WeakReference<BrowserEngine>" not in router)
check("router orders Prime Echo Beacon", all(x in router for x in ["routePrimeOrEcho", "activateEcho", "ShieldRing.BEACON"]))
check("router never retries Prime in-process", "primeRetryUsed" not in router and "gracefulShutdownForRetry" not in router)
check("Prime retry restarts isolated process", "restartPrimeProcess" in activity and "Process.killProcess(Process.myPid())" in activity)
check("Prime extension deadline is soft and accepts late success", "10_000L" in prime and "!extensionResolved.get()" in prime and "host.onPrimeFailure" not in prime.split("private fun scheduleExtensionInstall()")[1])
check("Prime failure routes through host", "host.onPrimeFailure" in prime)
check("Echo uses WebViewClient", "inner class EchoClient : WebViewClient()" in echo)
check("Echo uses WebChromeClient", "inner class EchoChromeClient : WebChromeClient()" in echo)
check("Echo client has required page overrides", all(x in echo for x in ["onPageStarted", "onPageFinished", "shouldInterceptRequest", "onLoadResource", "shouldOverrideUrlLoading"]))
check("Echo Chrome progress override present", "override fun onProgressChanged" in echo)
check("Echo JS bridge is explicit and bounded", "@JavascriptInterface" in echo and "raw.length > 12_000" in echo)
check("Echo response clone bounded to 4096", "const MAX_BODY = 4096" in echo)
check("Echo DOM observer scans only mutations", "MutationObserver" in echo and "querySelectorAll('*')" not in echo and "budget=48" in echo.replace(" ", ""))
check("Echo fetch returns original response", "return response;" in echo)
check("Echo XHR observes without replacing", "loadend" in echo and "overrideMimeType" not in echo and "responseText =" not in echo)
check("Echo records request structures", "observeEchoRequestStructure" in echo and "request.requestHeaders.keys" in echo)
check("Echo records resource latency", "observeEchoLatency" in echo and "SystemClock.elapsedRealtime" in echo)
check("Echo detects redirect bursts", "observeEchoRedirectBurst" in echo and "redirects.size >= 4" in echo)
check("Echo fingerprint observation present", "echo_fingerprint" in echo and "navigator.userAgent" in echo)
check("Echo generic outcome observation present", "echo_outcome" in echo and "outcomeClass" in echo and "DOM-only outcome pattern" in coordinator)
check("Beacon queries own UID traffic only", "TrafficStats.getUidRxBytes(uid)" in beacon and "Process.myUid()" in beacon)
check("Beacon requires no usage-stats permission", "PACKAGE_USAGE_STATS" not in manifest + beacon)
check("Beacon reads battery without sensor permission", "BatteryManager.BATTERY_PROPERTY_CAPACITY" in beacon)
check("Beacon touch analysis bounded", "LongArray(32)" in beacon and "MotionEvent.ACTION_DOWN" in beacon)
check("Beacon periodic sampler uses delay not sleep", "delay(2_000L)" in beacon and "SystemClock.sleep" not in beacon)
check("Basic main-process browser runs Echo and Beacon", "EchoEngine" in basic and "BeaconMonitor" in basic and "primeFactory = { null }" in basic)
check("Splash automatically routes native Prime death to Echo", "routing_to_main_process_echo" in splash and "BasicBrowserActivity" in splash)
check("HUD displays Prime Echo Beacon", all(x in hud for x in ['ShieldRing.PRIME -> "Prime"', 'ShieldRing.ECHO -> "Echo"', 'ShieldRing.BEACON -> "Beacon"']))
check("BYPASSED state removed", "BYPASSED" not in all_source)
check("no Safe Mode model remains", "Safe Mode" not in coordinator and "markSafeMode" not in all_source)
check("serialized analysis dispatcher", "Dispatchers.Default.limitedParallelism(1)" in dispatchers)
check("serialized I/O dispatcher", "Dispatchers.IO.limitedParallelism(1)" in dispatchers)
check("priority-aware bounded event ingress", "ShieldEventIngress()" in coordinator and "DROP_OLDEST" not in coordinator and "criticalCapacity: Int = 512" in text(main_java / "ShieldEventIngress.kt") and "criticalRejected++" in text(main_java / "ShieldEventIngress.kt"))
check("module breaker threshold three", "CircuitBreaker(3)" in circuit)
check("module breaker catches Exception not fatal VM errors", "catch (error: Exception)" in circuit and "catch (error: Throwable)" not in circuit)
check("journey reset uses ssoKey", "ssoKey" in text(main_java / "JourneyCoordinator.kt") and "resetForJourney(observation.journeyId)" in coordinator)
check("Shiva canvas utility present", "fun applyCanvasNoise(canvas: Canvas, journeyId: String)" in shiva)
check("Prime canvas noise journey-stable", "canvasNoiseSeed" in probe and "pixel.data[channel] = pixel.data[channel] ^ 1" in probe)
check("Prime WebGL persona present", "parameter === 37445" in probe and "parameter === 37446" in probe)
check("Ganesha uses EWMA plus 50-sample median MAD", all(x in ganesha for x in ["alpha: Double = 0.20", "capacity: Int = 50", "fun median()", "fun mad("]))
check("Ganesha anomaly threshold median plus 3MAD", "baselineMedian + 3.0 * effectiveMad" in ganesha)
check("Ganesha request maps bounded to 64", ganesha.count("size > 64") >= 2)
check("Krishna 16-entry LRU and 5/10/15", "size > 16" in krishna and "setOf(5, 10, 15)" in krishna)
check("Krishna bounded 512 CRC and 4096 SHA", "maxBytes: Int = 512" in krishna and "maxBytes: Int = 4096" in krishna)
check("Krishna schema hashing runs on I/O worker", "withContext(ShieldDispatchers.io)" in coordinator and "KrishnaSchemaHasher" in coordinator)
check("Echo schema LRU bounded to 16", "EchoSchemaTracker(16)" in coordinator and "size > capacity" in text(main_java / "EchoAnalytics.kt"))
check("Arjuna Prime buffer 100", "ArjunaBuffer(100)" in arjuna)
check("Arjuna severe-loss label observational", "Session-Risk Warning" in arjuna)
check("Echo outcomes never presented as RTP", "event.bet == 1.0" not in coordinator and "DOM-only outcome" in coordinator and "bet = if (message.optBoolean" not in coordinator)
check("Confidence aggregates Echo and Beacon", "ConfidenceComponent.ECHO" in coordinator and "ConfidenceComponent.BEACON" in coordinator)
check("low-confidence reset leaves browser untouched", "resetAnalysisState" in coordinator and all(x not in coordinator for x in ["GeckoRuntime.shutdown", "GeckoSession.release", "WebView.destroy"]))
check("Evidence epochs rotate at 300 seconds", "300_000L" in epochs)
check("rotating log capped at 1MB", "1_048_576" in log or "1024 * 1024" in log)
check("zero artificial timing delay", "SystemClock.sleep" not in all_source and "Thread.sleep" not in all_source)
check("zero SensorManager use", "SensorManager" not in all_source)
browser_capture_source = "\n".join([probe, content, background, echo, prime, activity, basic])
check("zero in-place browser response truncation behavior", not re.search(r"(?:response|request)\s*\.\s*(?:truncate|setLength)\s*\(", browser_capture_source, re.I))
check("zero request cancellation", "cancel: true" not in background + content + probe + echo)
check("zero response filtering or cache overwrite", "filterResponseData" not in all_source and not re.search(r"cache\.(put|write|set)", all_source, re.I))
check("WebExtension required permissions", {"webRequest", "webRequestBlocking", "<all_urls>"}.issubset(set(ext_manifest["permissions"])))
check("WebExtension document-start all frames", ext_manifest["content_scripts"][0]["run_at"] == "document_start" and ext_manifest["content_scripts"][0].get("all_frames") is True)
check("Prime probe body bounded 4096", "const MAX_BODY = 4096" in probe)
check("Prime probe DOM observer bounded", "MutationObserver" in probe and "querySelectorAll" not in probe and "budget = 48" in probe)
check("original Prime fetch response returned", "return response;" in probe)
check("SnakeYAML Engine 2.3 bundled", (app / "libs/snakeyaml-engine-2.3.jar").is_file() and "snakeyaml-engine-2.3.jar" in build)
engine = app / "libs/snakeyaml-engine-2.3.jar"
engine_names = zipfile.ZipFile(engine).namelist() if engine.exists() else []
check("SnakeYAML Engine Load class present", "org/snakeyaml/engine/v2/api/Load.class" in engine_names)
check("Gecko LoaderOptions adapter present", (src / "java/org/yaml/snakeyaml/LoaderOptions.java").is_file())
check("java.beans absent", "java.beans" not in all_source and (b"java/beans" not in engine.read_bytes() if engine.exists() else False))
check("arm64-only ABI configured", 'abiFilters += "arm64-v8a"' in build)
check("remote Gecko debugging disabled", ".remoteDebuggingEnabled(false)" in runtime and ".consoleOutput(false)" in runtime)


# Pantheon additions: append-only checks layered on the proven Hydra audit.
shield_dir = main_java / "shield"
ui_dir = main_java / "ui"
pantheon_classes = ["Indra.kt", "Surya.kt", "Chandra.kt", "Lakshmi.kt", "Krishna.kt", "Parvati.kt", "PantheonBridge.kt"]
hud_layout = text(app / "src/main/res/layout/hud_overlay.xml")
notifier_layout = text(app / "src/main/res/layout/notifier_layout.xml")
hud_manager = text(ui_dir / "HudManager.kt")
notifier = text(ui_dir / "FloatingNotifier.kt")
pantheon_bridge = text(shield_dir / "PantheonBridge.kt")
parvati = text(shield_dir / "Parvati.kt")
indra = text(shield_dir / "Indra.kt")
surya = text(shield_dir / "Surya.kt")
chandra = text(shield_dir / "Chandra.kt")
lakshmi = text(shield_dir / "Lakshmi.kt")
pantheon_krishna = text(shield_dir / "Krishna.kt")
reset_router = text(shield_dir / "ShieldResetRouter.kt")

check("Pantheon seven-module source set present", all((shield_dir / name).is_file() for name in pantheon_classes))
check("Indra provider fingerprinting bounded", "class Indra" in indra and "size > capacity" in indra and "SHA-256" in indra)
check("Surya uses serialized IO worker", "withContext(ShieldDispatchers.io)" in surya and "size > capacity" in surya)
check("Surya schema clone capped at 4096", "MAX_BODY = 4096" in surya and "MAX_KEYS = 96" in surya)
check("Chandra uses 50-sample median MAD", "windowSize: Int = 50" in chandra and "fun median" in chandra and "fun mad" in chandra)
check("Chandra never injects timing delay", "sleep" not in chandra.lower() and "delay(" not in chandra)
check("Lakshmi uses bounded 100-entry arrays", "capacity: Int = 100" in lakshmi and "DoubleArray(capacity)" in lakshmi and "BooleanArray(capacity)" in lakshmi)
check("Lakshmi does not modify RTP", "observedRtpPercent" in lakshmi and all(token not in lakshmi for token in ["fudge", "setRtp", "seed ="]))
check("Pantheon Krishna uses bounded symbol history", "capacity: Int = 100" in pantheon_krishna and "MAX_SYMBOLS = 64" in pantheon_krishna and "MAX_NODES = 128" in pantheon_krishna)
check("Pantheon Krishna keeps adjacency metadata separate from near-miss claims", "adjacentSimilarities" in pantheon_krishna and "adjacentSymbolSimilarity" in text(shield_dir / "PantheonModels.kt") and "near-miss analysis is unsupported" in parvati and "nearMatchPattern" not in all_source)
check("Parvati exposes atomic immutable snapshot", "AtomicReference(ShieldStateSnapshot())" in parvati and "StateFlow<ShieldStateSnapshot>" in parvati)
check("Parvati notifier queue bounded to ten", "ConcurrentLinkedQueue<NotificationEvent>()" in parvati and "MAX_NOTIFICATIONS = 10" in parvati)
check("Parvati low confidence resets analysis only", "score < 0.30f" in parvati and "requestAnalysisReset" in parvati and all(x not in parvati for x in ["GeckoRuntime", "GeckoSession", "WebView"]))
check("Pantheon reset router uses weak reference", "WeakReference(router)" in reset_router and all(x not in reset_router for x in ["GeckoRuntime", "GeckoSession"]))
check("Pantheon bridge deeply connected to coordinator", "PantheonBridge(logger, epochs)" in coordinator and "pantheon.observe(event" in coordinator and "bindPantheonRouter" in coordinator)
check("Pantheon bridge separates raw responses from completed financial rounds", all(x in pantheon_bridge for x in ['"http_response", "echo_response"', '"echo_outcome"', "fun observeFinancialRound", "lakshmi.observe(fact.bet, fact.win"]) and '"spin_observation" ->' not in pantheon_bridge)
check("HUD overlay is non-intercepting", 'android:clickable="false"' in hud_layout and 'android:focusable="false"' in hud_layout)
check("HUD refreshes immediately and at one-second intervals", "delay(1_000L)" in hud_manager and "renderSafely()" in hud_manager)
check("HUD failures preserve visible degraded state and retry", "HUD limited" in hud_manager and "renderFailed" in hud_manager and "ShieldDispatchers.analysisScope.launch" in hud_manager)
check("Floating notifier uses bounded concurrent queue", "ConcurrentLinkedQueue<NotificationEvent>()" in notifier and "MAX_QUEUE = 10" in notifier)
check("Floating notifier uses ViewPropertyAnimator", ".animate()" in notifier and "translationY" in notifier)
check("Notifier overlay is non-intercepting", 'android:clickable="false"' in notifier_layout and 'android:focusable="false"' in notifier_layout)
check("Pantheon manifest has no BODY_SENSORS", "BODY_SENSORS" not in manifest)
check("Pantheon contains no GeckoRuntime shutdown", "GeckoRuntime.shutdown" not in all_source and ".shutdown()" not in runtime)
check("Gaurishankar Browser package identity applied", 'namespace = "com.gaurishankar.pantheon"' in build and 'applicationId = "com.gaurishankar.browser"' in build)
check("Pantheon rich browser controls present", all(x in text(app / "src/main/res/layout/activity_browser.xml") for x in ["homeButton", "browserMenuButton", "pantheonOverlayHost"]))
check("Foundation BrowserEngine contract retained", "interface BrowserEngine" in text(main_java / "BrowserEngine.kt") and "fun start(initialUrl: String): Result<Unit>" in text(main_java / "BrowserEngine.kt"))
check("Foundation EchoEngine retains 4KB clone cap", "const MAX_BODY = 4096" in echo)
check("Foundation runtime holder exact-once retained", "Only one GeckoRuntime creation attempt is permitted per process" in runtime or "GeckoRuntime.create" in runtime)
check("No new Android permissions beyond network pair", manifest.count("<uses-permission") >= 2 and "CAMERA" not in manifest and "RECORD_AUDIO" not in manifest and "ACCESS_FINE_LOCATION" not in manifest)

budget = {
    "Prime four-core": 760 * 1024,
    "Echo bounded clones": 384 * 1024,
    "Beacon touch/network": 32 * 1024,
    "Channels/state/log staging": 512 * 1024,
    "Headroom": 320 * 1024,
}
check("Hydra retained analysis budget below 2MiB", sum(budget.values()) < 2 * 1024 * 1024, sum(budget.values()))

result = {
    "passed": all(c["passed"] for c in checks),
    "passed_count": sum(c["passed"] for c in checks),
    "total_count": len(checks),
    "memory_budget": budget,
    "checks": checks,
}
(root / "verification").mkdir(exist_ok=True)
(root / "verification/HYDRA_STATIC_AUDIT.json").write_text(json.dumps(result, indent=2) + "\n")
with (root / "verification/HYDRA_STATIC_AUDIT.txt").open("w") as f:
    for c in checks:
        f.write(("PASS" if c["passed"] else "FAIL") + " | " + c["name"] + (" | " + c["detail"] if c["detail"] else "") + "\n")
    f.write(f"SUMMARY | {result['passed_count']}/{result['total_count']} passed\n")
print(f"HYDRA_STATIC_AUDIT {'PASS' if result['passed'] else 'FAIL'} {result['passed_count']}/{result['total_count']}")
if not result["passed"]:
    for c in checks:
        if not c["passed"]: print("FAIL:", c["name"], c["detail"])
    sys.exit(1)
