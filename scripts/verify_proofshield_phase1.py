#!/usr/bin/env python3
from pathlib import Path
import json, re, sys
root = Path(__file__).resolve().parents[1]
base = root / 'app/src/main/java/com/gaurishankar/pantheon'
checks=[]
def txt(p): return p.read_text(errors='ignore') if p.exists() else ''
def check(name, ok, detail=''): checks.append({'name':name,'passed':bool(ok),'detail':str(detail)})
models=txt(base/'proofshield/EvidenceModels.kt')
normalizer=txt(base/'proofshield/EvidenceNormalizer.kt')
bus=txt(base/'proofshield/EvidenceBus.kt')
adjudicator=txt(base/'proofshield/ParvatiAdjudicator.kt')
adapter=txt(base/'ShieldEventEvidenceAdapter.kt')
coordinator=txt(base/'ShieldCoordinator.kt')
ingress=txt(base/'ShieldEventIngress.kt')
parvati=txt(base/'shield/Parvati.kt')
prime=txt(root/'app/src/prime/java/com/gaurishankar/pantheon/PrimeEngine.kt')
runtime=txt(root/'app/src/prime/java/com/gaurishankar/pantheon/BrowserRuntimeHolder.kt')
sessions=txt(root/'app/src/prime/java/com/gaurishankar/pantheon/BrowserSessionHolder.kt')
check('Nine canonical Shield IDs', all(x in models for x in ['SHIVA','INDRA','GANESHA','CHANDRA','SURYA','KRISHNA','LAKSHMI','ARJUNA','PARVATI']))
check('One primary ingress plus bounded derived-critical publisher', coordinator.count('evidenceBus.publish(')==2 and coordinator.count('val canonical = evidenceBus.publish(')==2 and 'private fun submitDerivedCriticalEvidence' in coordinator and 'body = null' in coordinator and 'type = "integrity_contradiction"' in coordinator)
check('Canonical event adapter used', 'ShieldEventEvidenceAdapter.adapt' in coordinator)
check('Duplicate source-event suppression', 'seen.containsKey(dedupeKey)' in bus and 'duplicateEvents++' in bus)
check('Critical ingress never silently drops', 'criticalRejected++' in ingress and 'Critical Shield ingress full' in coordinator and 'stateStore.captureGap(message)' in coordinator)
check('Bounded ingress capacities', all(x in ingress for x in ['criticalCapacity: Int = 512','normalCapacity: Int = 1024','telemetryCapacity: Int = 2048']))
check('Selective 16 KiB recognized capture', 'recognizedPayloadLimit: Int = 16 * 1024' in normalizer)
check('Default 4 KiB capture', 'normalPayloadLimit: Int = 4 * 1024' in normalizer)
check('Stable session journey frame document IDs', all(x in normalizer for x in ['sessionId','journeyId','frameId','documentId']))
check('Round analysis requires round and rules IDs', 'missing += "roundId"' in normalizer and 'missing += "rulesVersion"' in normalizer)
check('WebSocket metadata and hash binding', 'WebSocketMetadata' in models and 'payloadHash.ifBlank { payloadHash }' in normalizer)
check('Versioned provider adapter interface', 'interface ProviderAdapter' in models and 'val version: Int' in models)
check('Coverage map records all states', all(x in bus for x in ['.complete++','.partial++','.missing++','.duplicate++']))
check('Visible evidence loss snapshot', 'EvidenceLossSnapshot' in models and 'criticalRejected' in models and 'normalDropped' in models)
check('Single Parvati warning deduplicator', 'ParvatiAdjudicator' in parvati and parvati.count('adjudicator.adjudicate(')==1)
check('Warnings include safe next action', all(x in parvati for x in ['Continue observing','Pause and review the evidence','Stop the session and export evidence']))
check('Prime exact-one runtime preserved', (prime+runtime+sessions).count('GeckoRuntime.create(')==1)
child_block = re.search(r'fun newChild[\s\S]{0,500}', sessions)
check('Child session unopened rule preserved', child_block is not None and 'GeckoSession()' in child_block.group(0) and '.open(' not in child_block.group(0))
check('No binary APK patch workflow added', not any(x in '\n'.join(map(txt, base.rglob('*.kt'))) for x in ['resources.arsc','BinaryXml','APK Sig Block']))
passed=sum(c['passed'] for c in checks)
out={'passed':passed,'total':len(checks),'checks':checks}
(root/'verification/PROOFSHIELD_PHASE1_STATIC_AUDIT.json').write_text(json.dumps(out,indent=2))
(root/'verification/PROOFSHIELD_PHASE1_STATIC_AUDIT.txt').write_text('\n'.join(f"[{'PASS' if c['passed'] else 'FAIL'}] {c['name']} {c['detail']}" for c in checks)+f"\nTOTAL {passed}/{len(checks)}\n")
print(f'PROOFSHIELD_PHASE1_STATIC {passed}/{len(checks)}')
for c in checks:
    if not c['passed']: print('FAIL',c['name'],c['detail'])
sys.exit(0 if passed==len(checks) else 1)
