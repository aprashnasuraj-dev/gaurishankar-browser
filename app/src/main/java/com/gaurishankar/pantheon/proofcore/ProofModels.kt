package com.gaurishankar.pantheon.proofcore

import com.gaurishankar.pantheon.proofshield.CanonicalEvidence
import com.gaurishankar.pantheon.proofshield.ProofGrade


enum class SigningSecurityLevel { SOFTWARE, TRUSTED_ENVIRONMENT, STRONGBOX, UNKNOWN }

data class ChainedEvidence(
    val chainIndex: Long,
    val previousHash: String,
    val eventHash: String,
    val evidence: CanonicalEvidence
)

data class ProofCoverageManifest(
    val formatVersion: Int = 1,
    val generatedAtMs: Long,
    val totalCanonicalEvents: Long,
    val chainedEvents: Long,
    val completeRounds: Long,
    val partialRounds: Long,
    val captureGaps: Long,
    val opaquePayloads: Long,
    val decodedPayloads: Long,
    val processResets: Long,
    val rejectedCriticalEvents: Long,
    val eventTypeCounts: Map<String, Long>,
    val coverageCounts: Map<String, Long>,
    val limitations: Set<String>,
    val proofGrade: ProofGrade,
    val explanation: String
)

data class EvidenceCheckpoint(
    val formatVersion: Int = 2,
    val chainHead: String,
    val eventCount: Long,
    val lastEvidenceSequence: Long,
    val createdAtMs: Long,
    val signerId: String,
    val coverageManifestHash: String = "",
    val proofGrade: ProofGrade = ProofGrade.P0_INCOMPLETE
)

data class SignedCheckpoint(
    val checkpoint: EvidenceCheckpoint,
    val algorithm: String,
    val signature: ByteArray,
    val publicKey: ByteArray,
    val certificateChain: List<ByteArray>,
    val securityLevel: SigningSecurityLevel,
    val attestationChallenge: ByteArray? = null
)

data class ProofVerificationResult(
    val valid: Boolean,
    val errors: List<String>,
    val verifiedEvents: Int,
    val signatureValid: Boolean,
    val chainValid: Boolean,
    val coverageManifestValid: Boolean = true,
    val coverageManifestPresent: Boolean = false,
    val semanticGradeValid: Boolean = true,
    val proofGrade: ProofGrade = ProofGrade.P0_INCOMPLETE
)

/**
 * Fully decoded ProofCore bundle. The raw manifest bytes are retained because the
 * signed checkpoint binds the exact serialized bytes, not merely a re-created object.
 */
data class ProofBundleContents(
    val entries: List<ChainedEvidence>,
    val signedCheckpoint: SignedCheckpoint,
    val coverageManifest: ProofCoverageManifest?,
    val coverageManifestBytes: ByteArray?
)


data class ProofCheckpointExport(
    val entries: List<ChainedEvidence>,
    val signedCheckpoint: SignedCheckpoint,
    val coverageManifest: ProofCoverageManifest
)

data class ProofCoreSnapshot(
    val chainedEvents: Long,
    val pendingEvents: Int,
    val rejectedEvents: Long,
    val chainHead: String,
    val lastEvidenceSequence: Long,
    val integrityAnchor: String = "",
    val sequenceGaps: Long = 0L,
    val sequenceRegressions: Long = 0L,
    val timestampRegressions: Long = 0L,
    val duplicateSourceIds: Long = 0L,
    val strictIntegrity: Boolean = true,
    val completeRounds: Long = 0L,
    val partialRounds: Long = 0L,
    val captureGaps: Long = 0L,
    val manifestHash: String = "",
    val proofGrade: ProofGrade = ProofGrade.P0_INCOMPLETE,
    val proofExplanation: String = "No complete round evidence collected",
    val journalRecoveredEvents: Long = 0L,
    val journalDurableAppends: Long = 0L,
    val journalWriteFailures: Long = 0L,
    val journalFullRejections: Long = 0L,
    val journalCorruptRecords: Long = 0L,
    val journalTruncatedBytes: Long = 0L,
    val journalFileBytes: Long = 0L
)
