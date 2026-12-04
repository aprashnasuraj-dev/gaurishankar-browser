#!/usr/bin/env python3
from pathlib import Path
import json, sys

root = Path(__file__).resolve().parents[1]
checks = []

def txt(path: Path) -> str:
    return path.read_text(errors='ignore') if path.exists() else ''

def ck(name: str, ok: bool, detail: str = '') -> None:
    checks.append({'name': name, 'passed': bool(ok), 'detail': str(detail)})

coord = txt(root/'app/src/main/java/com/gaurishankar/pantheon/ShieldCoordinator.kt')
state = txt(root/'app/src/main/java/com/gaurishankar/pantheon/ShieldStateStore.kt')
models = txt(root/'app/src/main/java/com/gaurishankar/pantheon/ShieldModels.kt')
sanitizer = txt(root/'app/src/main/java/com/gaurishankar/pantheon/proofshield/ShieldEventSanitizer.kt')
prime = txt(root/'app/src/main/assets/extensions/gaurishankar-shield/probe.js')
echo = txt(root/'app/src/main/java/com/gaurishankar/pantheon/EchoEngine.kt')
hud = txt(root/'app/src/main/java/com/gaurishankar/pantheon/ui/HudManager.kt') + txt(root/'app/src/main/java/com/gaurishankar/pantheon/HudRenderer.kt')
diagnostics = txt(root/'app/src/main/java/com/gaurishankar/pantheon/DiagnosticsActivity.kt')
audit = txt(root/'ci/audit_source.sh')
all_settings = '\n'.join(txt(p) for p in [
    root/'app/src/main/java/com/gaurishankar/pantheon/DiagnosticsActivity.kt',
    root/'app/src/main/java/com/gaurishankar/pantheon/userprotection/UserProtectionModels.kt',
    root/'app/src/main/java/com/gaurishankar/pantheon/userprotection/UserProtectionManager.kt',
])

ck('Navigation automatically enters Shield coordinator', 'fun observeNavigation(url: String)' in coord and 'type = "navigation"' in coord)
ck('Origin change resets bounded journey analysis', 'journey.observeUrl(event.url, topLevelNavigation)' in coord and 'if (observation.changed)' in coord and 'resetForJourney(observation.journeyId)' in coord)
ck('Journey reset recreates root state', 'stateStore.resetForJourney' in coord and 'ShieldState(' in state)
ck('No manual Shield/provider URL registration setting', 'provider_url' not in all_settings.lower() and 'shield_url' not in all_settings.lower() and 'allowlist_url' not in all_settings.lower())
ck('Only neutral safety URL remains configurable', 'neutralUrl' in all_settings and 'No website registration' in diagnostics)
ck('Prime text prefix bounded to 256', 'MAX_WS_TEXT_PREFIX = 256' in prime)
ck('Prime hashing bounded to 64 KiB', 'MAX_WS_HASH_BYTES = 65536' in prime)
ck('Prime frame rate bounded', 'MAX_WS_EVENTS_PER_SECOND = 64' in prime or 'MAX_WS_EVENTS_PER_SECOND=64' in prime)
ck('Echo text prefix bounded to 256', 'MAX_WS_TEXT_PREFIX = 256' in echo)
ck('Echo hashing bounded to 64 KiB', 'MAX_WS_HASH_BYTES = 65536' in echo)
ck('Echo frame rate bounded', 'MAX_WS_EVENTS_PER_SECOND = 64' in echo)
ck('Central sanitizer handles every WebSocket frame', 'event.type != "websocket_frame"' in sanitizer and 'ShieldEventSanitizer.sanitize' in coord)
ck('Sensitive frames withhold payload hash', 'detectedSensitive -> ""' in sanitizer and 'sensitiveRedacted = detectedSensitive' in sanitizer)
ck('Binary frames retain no body', 'val boundedText = if (textFrame)' in sanitizer and 'else null' in sanitizer)
ck('Root state exposes bounded WebSocket health', all(x in models for x in ['websocketFrames','sensitiveWebsocketFrames','lastWebsocketFrameBytes','lastWebsocketFrameHash','lastWebsocketHashComplete']))
ck('Coordinator records sanitized frame health', 'stateStore.websocketFrame(event)' in coord)
ck('HUD displays WebSocket health', 'WebSocket ${root.websocketFrames}' in hud and 'Sensitive ${root.sensitiveWebsocketFrames}' in hud)
ck('Diagnostics displays WebSocket capture health', '=== WebSocket capture health ===' in diagnostics)
ck('Prime capture fixture exists', (root/'scripts/proofshield-capture-smoke.mjs').exists())
ck('Echo capture fixture exists and is aggregate-gated', (root/'scripts/echo-websocket-smoke.mjs').exists() and 'node scripts/echo-websocket-smoke.mjs' in audit)

passed = sum(c['passed'] for c in checks)
out = {'passed': passed, 'total': len(checks), 'checks': checks}
verification = root/'verification'
verification.mkdir(exist_ok=True)
(verification/'DYNAMIC_CAPTURE_PHASE3_STATIC_AUDIT.json').write_text(json.dumps(out, indent=2))
(verification/'DYNAMIC_CAPTURE_PHASE3_STATIC_AUDIT.txt').write_text(
    '\n'.join(f"[{'PASS' if c['passed'] else 'FAIL'}] {c['name']} {c['detail']}" for c in checks)
    + f"\nTOTAL {passed}/{len(checks)}\n"
)
print(f'DYNAMIC_CAPTURE_PHASE3_STATIC {passed}/{len(checks)}')
for c in checks:
    if not c['passed']:
        print('FAIL', c['name'], c['detail'])
sys.exit(0 if passed == len(checks) else 1)
