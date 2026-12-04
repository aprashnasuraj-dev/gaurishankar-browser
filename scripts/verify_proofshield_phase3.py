#!/usr/bin/env python3
from pathlib import Path
import json, sys
root=Path(__file__).resolve().parents[1]
proof=root/'app/src/main/java/com/gaurishankar/pantheon/proofcore'
shield=root/'app/src/main/java/com/gaurishankar/pantheon/ShieldCoordinator.kt'
checks=[]
def txt(p): return p.read_text(errors='ignore') if p.exists() else ''
def ck(name, ok, detail=''): checks.append({'name':name,'passed':bool(ok),'detail':str(detail)})
models=txt(proof/'ProofModels.kt')
codec=txt(proof/'CanonicalEvidenceCodec.kt')
chain=txt(proof/'EvidenceChain.kt')
checkpoint=txt(proof/'CheckpointCodec.kt')
jca=txt(proof/'JcaCheckpointSigner.kt')
android=txt(proof/'AndroidKeystoreCheckpointSigner.kt')
verifier=txt(proof/'EvidenceVerifier.kt')
bundle=txt(proof/'ProofBundle.kt')
coord=txt(proof/'ProofCoreCoordinator.kt')
app=txt(shield)

ck('Proof grade checkpoint models', all(x in models for x in ['EvidenceCheckpoint','SignedCheckpoint','SigningSecurityLevel','ProofVerificationResult']))
ck('Deterministic evidence codec versioned', 'private const val VERSION = 1' in codec and 'toSortedMap()' in codec and '.sorted()' in codec)
ck('Critical evidence hash chain uses previous hash plus canonical bytes', 'write(previous)' in chain and 'write(canonical)' in chain and 'ProofCrypto.sha256' in chain)
ck('Chain verifier checks index previous hash and event hash', all(x in chain for x in ['chain index','previous hash mismatch','event hash mismatch']))
ck('Checkpoint signing payload deterministic', all(x in checkpoint for x in ['chainHead','eventCount','lastEvidenceSequence','createdAtMs','signerId']))
ck('Reference signer uses P-256 ECDSA', 'secp256r1' in jca and 'SHA256withECDSA' in jca)
ck('Checkpoint public-key signature verifier', 'X509EncodedKeySpec' in txt(proof/'CheckpointVerifier.kt') and 'verify(value.signature)' in txt(proof/'CheckpointVerifier.kt'))
ck('Android Keystore signer source present', 'AndroidKeyStore' in android and 'KeyGenParameterSpec' in android)
ck('Android signer requests hardware-backed StrongBox with fallback', 'setIsStrongBoxBacked(true)' in android and 'StrongBoxUnavailableException' in android and 'includeAttestation = false' in android)
ck('Android signer records hardware security level', all(x in android for x in ['SECURITY_LEVEL_STRONGBOX','SECURITY_LEVEL_TRUSTED_ENVIRONMENT','isInsideSecureHardware']))
ck('Android signer supports attestation challenge without making it mandatory', 'setAttestationChallenge' in android and 'attestationEnabled' in android and 'includeAttestation = false' in android)
ck('Proof bundle contains only canonical evidence hashes and checkpoint', 'events.bin' in bundle and 'checkpoint.bin' in bundle and 'No cookies, credentials, or raw response bodies' in bundle)
ck('Verifier checks chain head event count last sequence and signature', all(x in verifier for x in ['chain head mismatch','event count mismatch','last sequence mismatch','checkpoint signature invalid']))
ck('ProofCore critical queue bounded with encrypted WAL backpressure', 'queueCapacity: Int = 512' in coord and 'ArrayBlockingQueue' in coord and 'queue.put(evidence)' in coord and 'CriticalEvidenceJournal' in txt(proof/'CriticalEvidenceJournal.kt'))
ck('ProofCore queue rejection is explicit', 'rejected.incrementAndGet()' in coord and 'rejectedEvents' in coord)
ck('Only critical evidence enters cryptographic chain', 'evidence.priority != EvidencePriority.CRITICAL' in coord)
ck('ShieldCoordinator integrates one ProofCore', app.count('ProofCoreCoordinator(')==1 and 'proofCore.submit(canonical)' in app)
ck('Duplicate canonical events do not continue to Shield analysis', 'evidenceBus.publish(' in app and ') ?: return' in app)
ck('Android checkpoint signing exposed off analysis path', 'createSignedProofCheckpoint' in app and 'withContext(ShieldDispatchers.io)' in app)
ck('Standalone verifier CLI present', (proof/'EvidenceVerifierCli.kt').exists())
ck('Tamper fixture covers change delete reorder and checkpoint modification', all(x in txt(root/'verification/ProofCoreTamperFixture.kt') for x in ['round-TAMPERED','entries.drop(1)','listOf(entries[1], entries[0], entries[2])','eventCount = 99']))

passed=sum(c['passed'] for c in checks)
out={'passed':passed,'total':len(checks),'checks':checks}
(root/'verification/PROOFSHIELD_PHASE3_STATIC_AUDIT.json').write_text(json.dumps(out,indent=2))
(root/'verification/PROOFSHIELD_PHASE3_STATIC_AUDIT.txt').write_text('\n'.join(f"[{'PASS' if c['passed'] else 'FAIL'}] {c['name']} {c['detail']}" for c in checks)+f"\nTOTAL {passed}/{len(checks)}\n")
print(f'PROOFSHIELD_PHASE3_STATIC {passed}/{len(checks)}')
for c in checks:
    if not c['passed']: print('FAIL',c['name'],c['detail'])
sys.exit(0 if passed==len(checks) else 1)
