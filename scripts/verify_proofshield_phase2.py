#!/usr/bin/env python3
from pathlib import Path
import json, re, sys
root=Path(__file__).resolve().parents[1]
java=root/'app/src/main/java/com/gaurishankar/pantheon'
ext=root/'app/src/main/assets/extensions/gaurishankar-shield'
checks=[]
def txt(p): return p.read_text(errors='ignore') if p.exists() else ''
def ck(name, ok, detail=''): checks.append({'name':name,'passed':bool(ok),'detail':str(detail)})
models=txt(java/'ShieldModels.kt')
adapter=txt(java/'ShieldEventEvidenceAdapter.kt')
coord=txt(java/'ShieldCoordinator.kt')
evidence_models=txt(java/'proofshield/EvidenceModels.kt')
normalizer=txt(java/'proofshield/EvidenceNormalizer.kt')
bus=txt(java/'proofshield/EvidenceBus.kt')
content=txt(ext/'content.js')
probe=txt(ext/'probe.js')
background=txt(ext/'background.js')
echo=txt(java/'EchoEngine.kt')
manifest=txt(root/'app/src/main/AndroidManifest.xml')

ck('ShieldEvent stable source/session/journey IDs', all(x in models for x in ['sourceEventId','sessionId','journeyId']))
ck('ShieldEvent frame/document IDs', all(x in models for x in ['frameId','documentId']))
ck('ShieldEvent round/rules IDs', all(x in models for x in ['roundId','rulesVersion']))
ck('ShieldEvent WebSocket metadata', all(x in models for x in ['websocketDirection','websocketOpcode','websocketPayloadLength','websocketPayloadHash']))
ck('Android adapter forwards stable IDs', all(x in adapter for x in ['suppliedSessionId = event.sessionId','suppliedJourneyId = event.journeyId','suppliedFrameId = event.frameId','suppliedDocumentId = event.documentId']))
ck('Android adapter forwards round/rules IDs', all(x in adapter for x in ['suppliedRoundId = event.roundId','suppliedRulesVersion = event.rulesVersion']))
ck('Coordinator recognizes 16 KiB endpoint classes', '16 * 1024' in coord and all(x in coord for x in ['SPIN','CONFIG','SETTLEMENT','PAYTABLE']))
ck('Coordinator default capture remains 4 KiB', '4 * 1024' in coord)
ck('Provider adapters are versioned', 'interface ProviderAdapter' in evidence_models and 'val version: Int' in evidence_models)
ck('Evidence normalizer binds stable IDs', all(x in normalizer for x in ['sessionId','journeyId','frameId','documentId']))
ck('Coverage map exposes complete/partial/missing/duplicate', all(x in bus for x in ['.complete++','.partial++','.missing++','.duplicate++']))
ck('Evidence loss counters are explicit', all(x in evidence_models for x in ['duplicateEvents','criticalRejected','normalDropped','telemetryDropped']))
ck('Content bridge creates stable IDs', all(x in content for x in ['randomId("session")','randomId("document")','randomId(window === window.top ? "top" : "frame")']))
ck('Content bridge reports capture loss', all(x in content for x in ['type: "capture_loss"','droppedNetwork','droppedMetadata','flushLossCounters']))
ck('Content bridge uses distinct event IDs', all(x in content for x in ['sourceEventId','bridgeEventId']))
ck('Probe uses selective 16 KiB recognized capture', 'const MAX_RECOGNIZED_BODY = 16384' in probe and 'payloadLimit(url)' in probe)
ck('Probe avoids truncated JSON false-invalid verdict', 'spin_partial' in probe and 'JSON capture prefix truncated before complete parse' in probe)
ck('Probe extracts round/rules from truncated prefixes', all(x in probe for x in ['prefixMetadata','prefixField','rulesVersion']))
ck('Probe captures WebSocket direction/opcode/length/hash', all(x in probe for x in ['websocketDirection','websocketOpcode','websocketPayloadLength','websocketPayloadHash']))
ck('Probe SHA-256 hashes WebSocket frames', 'crypto.subtle.digest("SHA-256", bytes)' in probe)
ck('Background captures websocket request metadata', 'types: ["xmlhttprequest", "websocket"]' in background)
ck('Background bounds pending requests', 'const MAX_PENDING = 64' in background and 'background_pending_eviction' in background)
ck('Background reports evidence loss', 'type: "capture_loss"' in background and 'pendingEvictions' in background)
ck('No global mixed-content override', 'MIXED_CONTENT_ALWAYS_ALLOW' not in manifest and 'usesCleartextTraffic="true"' not in manifest)
ck('Capture JS fixture exists', (root/'scripts/proofshield-capture-smoke.mjs').exists())
ck('Capture core fixture exists', (root/'verification/ProofShieldCaptureFixture.kt').exists())
ck('Echo observes WebSocket frames with bounded binary metadata', all(x in echo for x in ['ShieldWebSocket', 'websocket_frame', 'WEBSOCKET_BINARY', 'websocketPayloadLength']))

passed=sum(c['passed'] for c in checks)
out={'passed':passed,'total':len(checks),'checks':checks}
(root/'verification/PROOFSHIELD_PHASE2_STATIC_AUDIT.json').write_text(json.dumps(out,indent=2))
(root/'verification/PROOFSHIELD_PHASE2_STATIC_AUDIT.txt').write_text('\n'.join(f"[{'PASS' if c['passed'] else 'FAIL'}] {c['name']} {c['detail']}" for c in checks)+f"\nTOTAL {passed}/{len(checks)}\n")
print(f'PROOFSHIELD_PHASE2_STATIC {passed}/{len(checks)}')
for c in checks:
    if not c['passed']: print('FAIL',c['name'],c['detail'])
sys.exit(0 if passed == len(checks) else 1)
