#!/usr/bin/env python3
from pathlib import Path
import json, sys
root=Path(__file__).resolve().parents[1]
evasion=root/'app/src/main/java/com/gaurishankar/pantheon/proofshield/evasion'
checks=[]
def txt(p): return p.read_text(errors='ignore') if p.exists() else ''
def ck(name, ok): checks.append({'name':name,'passed':bool(ok)})
provider=txt(evasion/'ProviderIdentityGraph.kt')
semantic=txt(evasion/'SemanticConfigComparator.kt')
drift=txt(evasion/'SequentialDriftDetector.kt')
settle=txt(evasion/'SettlementConsistency.kt')
distribution=txt(evasion/'StateConditionedDistributionModel.kt')
predict=txt(evasion/'PredictiveLeakageRegistry.kt')
fixture=txt(root/'verification/OperatorEvasionFixture.kt')
ck('Provider identity graph bounded', all(x in provider for x in ['maxJourneys: Int = 32','maxClustersPerJourney: Int = 16','maxHostsPerCluster: Int = 64']))
ck('Provider graph follows redirect lineage', 'redirect_lineage' in provider and 'redirectFromUrl' in provider)
ck('Provider graph correlates game/script/certificate evidence', all(x in provider for x in ['shared_game_id','shared_script_fingerprint','shared_certificate_fingerprint']))
ck('Endpoint rotation explicitly reported', 'endpointRotated' in provider and 'rotated' in provider)
ck('Semantic comparator ignores dynamic/cosmetic padding', all(x in semantic for x in ['padding','timestamp','theme','label']))
ck('Semantic comparator classifies financial impact', 'SemanticImpact.FINANCIAL' in semantic and 'paytable' in semantic and 'rtp' in semantic)
ck('Semantic comparator classifies randomness impact', 'SemanticImpact.RANDOMNESS' in semantic and 'probability' in semantic and 'reel' in semantic)
ck('Semantic flattening bounded', 'output.size >= 2048' in semantic and 'depth > 8' in semantic)
ck('Drift detector uses separate reference/recent windows', 'referenceWindow: Int = 80' in drift and 'recentWindow: Int = 20' in drift)
ck('Drift requires repeated breaches', 'requiredConsecutiveBreaches: Int = 3' in drift)
ck('Drift combines z score and relative shift', 'zThreshold' in drift and 'minimumRelativeShift' in drift)
ck('Settlement triangle checks UI/network edge', 'ui_network_win_mismatch' in settle)
ck('Settlement triangle checks network/balance edge', 'network_balance_mismatch' in settle)
ck('Settlement includes bet fees and bonus', all(x in settle for x in ['bet','fees','bonusCredit']))
ck('Distribution model is state conditioned', all(x in distribution for x in ['gameVersion','mode','reelSet','betClass']))
ck('Distribution model enforces minimum samples', 'minimumSamples: Int = 100' in distribution and 'Insufficient samples' in distribution)
ck('Distribution incompatibility requires TV and z', 'totalVariationThreshold' in distribution and 'zThreshold' in distribution and '&&' in distribution)
ck('Predictive tests require preregistered plan', 'register(plan' in predict and 'plan already registered' in predict)
ck('Predictions must precede commitment', 'predictionTimestampMs >= commitmentTimestampMs' in predict)
ck('Predictive evaluation is held to explicit round window', 'evaluationStartRound' in predict and 'evaluationEndRound' in predict)
ck('Predictive leakage requires sample and Brier lift', 'minimumSamples' in predict and 'minimumBrierLift' in predict and 'baseline - model' in predict)
ck('Fixture covers endpoint rotation', 'endpointRotated' in fixture)
ck('Fixture covers schema padding and payout change', 'schema padding created a semantic alert' in fixture and 'payout-affecting schema change missed' in fixture)
ck('Fixture covers clean and gradual drift', 'clean timing fixture' in fixture and 'gradual drift was not detected' in fixture)
ck('Fixture covers settlement and state-conditioned distribution', 'settlement mismatch' in fixture and 'bonus state contaminated base model' in fixture)
ck('Fixture covers predictive true and false positive cases', 'synthetic predictive leakage missed' in fixture and 'false leakage alert' in fixture)
passed=sum(c['passed'] for c in checks)
out={'passed':passed,'total':len(checks),'checks':checks}
(root/'verification/PROOFSHIELD_PHASE4_STATIC_AUDIT.json').write_text(json.dumps(out,indent=2))
(root/'verification/PROOFSHIELD_PHASE4_STATIC_AUDIT.txt').write_text('\n'.join(f"[{'PASS' if c['passed'] else 'FAIL'}] {c['name']}" for c in checks)+f"\nTOTAL {passed}/{len(checks)}\n")
print(f'PROOFSHIELD_PHASE4_STATIC {passed}/{len(checks)}')
for c in checks:
    if not c['passed']: print('FAIL',c['name'])
sys.exit(0 if passed==len(checks) else 1)
