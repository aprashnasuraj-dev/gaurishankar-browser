package com.gaurishankar.pantheon.proofcore

import com.gaurishankar.pantheon.proofshield.ProofGrade
import java.nio.file.Path

object EvidenceVerifier {
    fun verify(
        entries: List<ChainedEvidence>,
        checkpoint: SignedCheckpoint,
        coverageManifest: ProofCoverageManifest? = null,
        coverageManifestBytes: ByteArray? = null
    ): ProofVerificationResult {
        val errors = EvidenceChain.verify(entries).toMutableList()
        val expectedHead = entries.lastOrNull()?.eventHash ?: ProofCrypto.hex(ByteArray(32))
        if (checkpoint.checkpoint.chainHead != expectedHead) errors += "checkpoint chain head mismatch"
        if (checkpoint.checkpoint.eventCount != entries.size.toLong()) errors += "checkpoint event count mismatch"
        val lastSequence = entries.lastOrNull()?.evidence?.sequence ?: 0L
        if (checkpoint.checkpoint.lastEvidenceSequence != lastSequence) errors += "checkpoint last sequence mismatch"

        val signatureValid = CheckpointVerifier.verify(checkpoint)
        if (!signatureValid) errors += "checkpoint signature invalid"

        val manifestErrors = verifyCoverageManifest(entries, checkpoint, coverageManifest, coverageManifestBytes)
        errors += manifestErrors
        val coverageManifestValid = manifestErrors.isEmpty()
        val semanticGradeValid = manifestErrors.none { it.startsWith("proof grade") || it.contains("requires P") }
        val chainValid = EvidenceChain.verify(entries).isEmpty() &&
            checkpoint.checkpoint.chainHead == expectedHead &&
            checkpoint.checkpoint.eventCount == entries.size.toLong() &&
            checkpoint.checkpoint.lastEvidenceSequence == lastSequence

        return ProofVerificationResult(
            valid = errors.isEmpty(),
            errors = errors.distinct(),
            verifiedEvents = entries.size,
            signatureValid = signatureValid,
            chainValid = chainValid,
            coverageManifestValid = coverageManifestValid,
            coverageManifestPresent = coverageManifest != null,
            semanticGradeValid = semanticGradeValid,
            proofGrade = checkpoint.checkpoint.proofGrade
        )
    }

    fun verify(path: Path): ProofVerificationResult = runCatching {
        val contents = ProofBundle.readContents(path)
        verify(
            entries = contents.entries,
            checkpoint = contents.signedCheckpoint,
            coverageManifest = contents.coverageManifest,
            coverageManifestBytes = contents.coverageManifestBytes
        )
    }.getOrElse { error ->
        ProofVerificationResult(
            valid = false,
            errors = listOf(error.message ?: error.javaClass.simpleName),
            verifiedEvents = 0,
            signatureValid = false,
            chainValid = false,
            coverageManifestValid = false,
            coverageManifestPresent = false,
            semanticGradeValid = false,
            proofGrade = ProofGrade.P0_INCOMPLETE
        )
    }

    private fun verifyCoverageManifest(
        entries: List<ChainedEvidence>,
        checkpoint: SignedCheckpoint,
        manifest: ProofCoverageManifest?,
        manifestBytes: ByteArray?
    ): List<String> {
        val errors = mutableListOf<String>()
        val signed = checkpoint.checkpoint
        val requiresManifest = signed.formatVersion >= 2 || signed.coverageManifestHash.isNotBlank()

        if (manifest == null) {
            if (requiresManifest) errors += "coverage manifest missing for signed checkpoint v${signed.formatVersion}"
            if (signed.eventCount == 0L && signed.proofGrade != ProofGrade.P0_INCOMPLETE) {
                errors += "proof grade ${signed.proofGrade.name} requires P0 when event count is zero"
            }
            return errors
        }

        val exactBytes = manifestBytes ?: ProofCoverageManifestCodec.encode(manifest)
        val actualHash = ProofCrypto.sha256Hex(exactBytes)
        val expectedHash = signed.coverageManifestHash.lowercase()
        if (expectedHash.length != 64 || expectedHash.any { it !in "0123456789abcdef" }) {
            errors += "coverage manifest hash is not a canonical SHA-256 value"
        } else if (actualHash != expectedHash) {
            errors += "coverage manifest hash mismatch"
        }

        if (manifest.formatVersion != 1) errors += "unsupported coverage manifest format ${manifest.formatVersion}"
        if (manifest.proofGrade != signed.proofGrade) errors += "proof grade mismatch between checkpoint and coverage manifest"
        if (manifest.chainedEvents != entries.size.toLong()) errors += "coverage manifest chained event count mismatch"
        if (manifest.chainedEvents != signed.eventCount) errors += "coverage manifest/checkpoint event count mismatch"
        if (manifest.totalCanonicalEvents < manifest.chainedEvents) errors += "coverage manifest canonical events below chained events"

        val numeric = mapOf(
            "totalCanonicalEvents" to manifest.totalCanonicalEvents,
            "chainedEvents" to manifest.chainedEvents,
            "completeRounds" to manifest.completeRounds,
            "partialRounds" to manifest.partialRounds,
            "captureGaps" to manifest.captureGaps,
            "opaquePayloads" to manifest.opaquePayloads,
            "decodedPayloads" to manifest.decodedPayloads,
            "processResets" to manifest.processResets,
            "rejectedCriticalEvents" to manifest.rejectedCriticalEvents
        )
        numeric.filterValues { it < 0L }.keys.forEach { errors += "coverage manifest negative counter: $it" }
        if (manifest.eventTypeCounts.values.any { it < 0L }) errors += "coverage manifest contains negative event type count"
        if (manifest.coverageCounts.values.any { it < 0L }) errors += "coverage manifest contains negative coverage count"

        val eventTypeTotal = manifest.eventTypeCounts.values.sumSafely()
        if (eventTypeTotal != manifest.totalCanonicalEvents) {
            errors += "coverage manifest event type total mismatch"
        }
        val coverageTotal = manifest.coverageCounts.values.sumSafely()
        if (coverageTotal != manifest.totalCanonicalEvents) {
            errors += "coverage manifest coverage total mismatch"
        }

        val maximumGrade = maximumDefensibleGrade(manifest, signed.eventCount)
        if (manifest.proofGrade.ordinal > maximumGrade.ordinal) {
            errors += "proof grade ${manifest.proofGrade.name} exceeds coverage limit ${maximumGrade.name}"
        }

        if (signed.eventCount == 0L && manifest.proofGrade != ProofGrade.P0_INCOMPLETE) {
            errors += "proof grade ${manifest.proofGrade.name} requires P0 when event count is zero"
        }
        if (manifest.completeRounds == 0L && manifest.proofGrade != ProofGrade.P0_INCOMPLETE) {
            errors += "proof grade ${manifest.proofGrade.name} requires P0 when no complete rounds exist"
        }
        return errors
    }

    /**
     * Coverage is a hard ceiling on evidence strength. It never promotes a grade.
     * - missing complete rounds or rejected critical evidence => P0
     * - known capture gaps/process resets => at most P1
     * - otherwise the analytical finding may retain its independently justified grade
     */
    private fun maximumDefensibleGrade(manifest: ProofCoverageManifest, eventCount: Long): ProofGrade = when {
        eventCount == 0L -> ProofGrade.P0_INCOMPLETE
        manifest.completeRounds == 0L -> ProofGrade.P0_INCOMPLETE
        manifest.rejectedCriticalEvents > 0L -> ProofGrade.P0_INCOMPLETE
        manifest.captureGaps > 0L || manifest.processResets > 0L -> ProofGrade.P1_OBSERVATION
        else -> ProofGrade.P5_INDEPENDENT
    }

    private fun Collection<Long>.sumSafely(): Long {
        var total = 0L
        for (value in this) {
            if (value > 0L && total > Long.MAX_VALUE - value) return Long.MAX_VALUE
            if (value < 0L && total < Long.MIN_VALUE - value) return Long.MIN_VALUE
            total += value
        }
        return total
    }
}
