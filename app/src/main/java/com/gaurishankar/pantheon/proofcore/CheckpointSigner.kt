package com.gaurishankar.pantheon.proofcore

interface CheckpointSigner {
    val signerId: String
    fun sign(checkpoint: EvidenceCheckpoint): SignedCheckpoint
}
