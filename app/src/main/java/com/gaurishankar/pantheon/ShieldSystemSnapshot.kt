package com.gaurishankar.pantheon

import com.gaurishankar.pantheon.proofcore.ProofCoreSnapshot
import com.gaurishankar.pantheon.proofshield.EvidenceBusSnapshot
import com.gaurishankar.pantheon.proofshield.ShieldCircuitState
import com.gaurishankar.pantheon.proofshield.ShieldId
import com.gaurishankar.pantheon.userprotection.ProtectionSnapshot

/** One revision-checked projection used by HUD, diagnostics, and incident export. */
data class ShieldSystemSnapshot(
    val capturedAtMs: Long,
    val revision: Long,
    val consistent: Boolean,
    val root: ShieldState,
    val ingress: ShieldEventIngress.Snapshot,
    val evidenceBus: EvidenceBusSnapshot,
    val proofCore: ProofCoreSnapshot,
    val protection: ProtectionSnapshot,
    val operational: Map<ShieldId, Boolean>,
    val circuits: List<ShieldCircuitState>
)
