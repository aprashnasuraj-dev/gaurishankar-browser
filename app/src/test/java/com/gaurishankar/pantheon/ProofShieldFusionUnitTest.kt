package com.gaurishankar.pantheon

import com.gaurishankar.pantheon.proofcore.EvidenceChain
import com.gaurishankar.pantheon.proofcore.CriticalEvidenceJournal
import com.gaurishankar.pantheon.proofcore.EvidenceVerifier
import com.gaurishankar.pantheon.proofcore.JcaCheckpointSigner
import com.gaurishankar.pantheon.proofcore.JcaJournalCipher
import com.gaurishankar.pantheon.proofcore.ProofBundle
import com.gaurishankar.pantheon.proofcore.ProofCoverageManifest
import com.gaurishankar.pantheon.proofcore.ProofCoverageManifestCodec
import com.gaurishankar.pantheon.proofcore.ProofCoreCoordinator
import com.gaurishankar.pantheon.proofshield.*
import com.gaurishankar.pantheon.proofshield.evasion.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.security.MessageDigest

class ProofShieldFusionUnitTest {
    @Test fun timingManipulationNeedsCorroboratedRepeatedStructure() {
        val detector = TimingManipulationDetector()
        var finding: FusionFinding? = null
        repeat(30) { index ->
            val event = ShieldEvent(type = "web_request_complete", category = "SPIN", durationMs = 100L, timestampMs = index * 1000L, url = "https://game.test/spin")
            finding = detector.observe(event, canonical(index + 1L, event, CaptureLayer.PRIME)) ?: finding
        }
        assertNotNull(finding)
        assertTrue(finding!!.corroboration.contains("coarse_latency_quantization"))
        assertTrue(finding!!.corroboration.contains("near_identical_latency_repetition"))
    }

    @Test fun syntheticRtpRequiresMultipleRepeatedBlockSignals() {
        val detector = SyntheticRtpDetector()
        var finding: FusionFinding? = null
        repeat(80) { index ->
            val win = if (index % 2 == 0) 0.0 else 1.0
            val event = ShieldEvent(type = "spin_observation", roundId = "r$index", bet = 1.0, win = win, valid = true, timestampMs = index.toLong())
            finding = detector.observe(event, canonical(index + 1L, event, CaptureLayer.PRIME)) ?: finding
        }
        assertNotNull(finding)
        assertTrue(finding!!.corroboration.size >= 2)
    }


    @Test fun timingQuantizationRoundsNearBoundaryMeasurements() {
        assertTrue(isNearQuantizationBoundary(49.99))
        assertTrue(isNearQuantizationBoundary(99.60))
        assertFalse(isNearQuantizationBoundary(48.99))
    }

    @Test fun syntheticRtpEvaluatesAProvisionalNineteenSpinBlock() {
        val detector = SyntheticRtpDetector()
        var sequence = 0L
        var finding: FusionFinding? = null

        fun spin(ratio: Double) {
            sequence++
            val event = ShieldEvent(
                type = "spin_observation",
                roundId = "partial-$sequence",
                bet = 1.0,
                win = ratio,
                valid = true,
                timestampMs = sequence
            )
            finding = detector.observe(event, canonical(sequence, event, CaptureLayer.PRIME)) ?: finding
        }

        fun block(oneCount: Int) {
            repeat(20 - oneCount) { spin(0.0) }
            repeat(oneCount) { spin(1.0) }
        }

        block(5)
        block(5)
        block(6)
        block(7)
        assertNull("completed blocks should not yet be sufficiently corroborated", finding)

        repeat(14) { spin(0.0) }
        repeat(4) { spin(1.0) }
        spin(0.75)

        assertNotNull("the 19-spin partial block should be evaluated provisionally", finding)
        assertTrue(finding!!.corroboration.contains("repeating_normalized_partial_payout_sum"))
    }

    @Test fun sequentialDriftResetClearsWindowsAndBreachState() {
        val detector = SequentialDriftDetector(
            referenceWindow = 8,
            recentWindow = 4,
            zThreshold = 1.0,
            minimumRelativeShift = 0.10,
            requiredConsecutiveBreaches = 2
        )
        repeat(12) { detector.observe(1.0) }
        var signal: DriftSignal? = null
        repeat(12) { signal = detector.observe(2.0) ?: signal }
        assertNotNull("fixture must first establish a drift breach", signal)

        detector.reset()
        repeat(11) { assertNull(detector.observe(2.0)) }
        repeat(20) { assertNull(detector.observe(2.0)) }
    }

    @Test fun evasionFusionStateBudgetStaysBelowPrimeTwoMiBLimit() {
        val estimatedBytes = EvasionFusionEngine().estimatedStateBytes()
        assertTrue("estimated fusion state was $estimatedBytes bytes", estimatedBytes < 2 * 1024 * 1024)
    }

    @Test fun duplicateSettlementPayloadConflictIsCritical() {
        val tracker = DelayedSettlementTracker()
        val first = ShieldEvent(type = "round_settlement", roundId = "round-1", win = 2.0, timestampMs = 1000L)
        tracker.observe(first, canonical(1L, first, CaptureLayer.PRIME, payloadHash = "aa"))
        val second = first.copy(timestampMs = 1100L)
        val findings = tracker.observe(second, canonical(2L, second, CaptureLayer.PRIME, payloadHash = "bb"))
        assertTrue(findings.any { it.code == "conflicting_settlement_payload" && it.severity == FusionSeverity.CRITICAL })
    }

    @Test fun independentLayerValueConflictIsCritical() {
        val consensus = CrossLayerConsensus()
        val prime = ShieldEvent(type = "round_settlement", roundId = "round-x", win = 1.0, timestampMs = 1000L)
        val echo = prime.copy(win = 2.0, timestampMs = 1001L)
        assertTrue(consensus.observe(prime, canonical(1L, prime, CaptureLayer.PRIME)) == null)
        val finding = consensus.observe(echo, canonical(2L, echo, CaptureLayer.ECHO))
        assertNotNull(finding)
        assertTrue(finding!!.severity == FusionSeverity.CRITICAL)
    }

    @Test fun parallelProofAnchorDetectsSequenceAndSourceAnomaliesWithoutChangingLegacyChain() {
        val chain = EvidenceChain()
        val e1 = canonical(1L, ShieldEvent(type = "round_settlement", roundId = "1", timestampMs = 10L), CaptureLayer.PRIME).copy(sourceEventId = "same")
        val e3 = canonical(3L, ShieldEvent(type = "round_settlement", roundId = "3", timestampMs = 9L), CaptureLayer.PRIME).copy(sourceEventId = "same")
        chain.append(e1); chain.append(e3)
        assertTrue(EvidenceChain.verify(chain.snapshot()).isEmpty())
        val strict = chain.integritySnapshot()
        assertFalse(strict.strict)
        assertTrue(strict.sequenceGaps > 0)
        assertTrue(strict.timestampRegressions > 0)
        assertTrue(strict.duplicateSourceIds > 0)
        assertTrue(strict.anchorHash.length == 64)
    }


    @Test fun encryptedCriticalJournalReplaysAcrossProofCoreRestart() {
        val directory = Files.createTempDirectory("pantheon-wal")
        val file = directory.resolve("critical.wal").toFile()
        val secret = ByteArray(32) { index -> (index + 1).toByte() }
        try {
            val firstJournal = CriticalEvidenceJournal(file, JcaJournalCipher(secret), maxFileBytes = 2L * 1024L * 1024L)
            val first = ProofCoreCoordinator(queueCapacity = 1, journal = firstJournal)
            try {
                assertTrue(first.submit(canonical(1L, ShieldEvent(type = "round_settlement", roundId = "r1", timestampMs = 10L), CaptureLayer.PRIME)))
                assertTrue(first.submit(canonical(2L, ShieldEvent(type = "capture_loss", timestampMs = 11L), CaptureLayer.PRIME)))
                assertTrue(first.awaitIdle())
                assertEquals(2L, first.snapshot().chainedEvents)
                assertEquals(2L, first.snapshot().journalDurableAppends)
            } finally {
                first.close()
            }

            val recoveredJournal = CriticalEvidenceJournal(file, JcaJournalCipher(secret), maxFileBytes = 2L * 1024L * 1024L)
            val recovered = ProofCoreCoordinator(queueCapacity = 1, journal = recoveredJournal)
            try {
                val snapshot = recovered.snapshot()
                assertEquals(2L, snapshot.chainedEvents)
                assertEquals(2L, snapshot.lastEvidenceSequence)
                assertEquals(2L, snapshot.journalRecoveredEvents)
                assertTrue(snapshot.strictIntegrity)
            } finally {
                recovered.close()
            }
        } finally {
            file.delete()
            directory.toFile().delete()
        }
    }

    @Test fun proofBundleVerifiesExactCoverageManifestBytes() {
        val chain = EvidenceChain()
        chain.append(canonical(1L, ShieldEvent(type = "round_settlement", roundId = "r1", timestampMs = 10L), CaptureLayer.PRIME))
        val entries = chain.snapshot()
        val manifest = proofManifest(
            totalEvents = 1,
            chainedEvents = 1,
            completeRounds = 1,
            proofGrade = ProofGrade.P1_OBSERVATION,
            eventTypes = mapOf("round_settlement" to 1L),
            coverage = mapOf("complete" to 1L)
        )
        val manifestBytes = ProofCoverageManifestCodec.encode(manifest)
        val signer = JcaCheckpointSigner.create()
        val checkpoint = signer.sign(
            chain.checkpoint(
                signerId = signer.signerId,
                createdAtMs = 20L,
                coverageManifestHash = sha256(manifestBytes),
                proofGrade = manifest.proofGrade
            )
        )
        val file = Files.createTempFile("pantheon-proof", ".zip")
        try {
            ProofBundle.write(file, entries, checkpoint, manifest)
            val verified = EvidenceVerifier.verify(file)
            assertTrue(verified.errors.joinToString(), verified.valid)
            assertTrue(verified.coverageManifestPresent)
            assertTrue(verified.coverageManifestValid)
            assertTrue(verified.semanticGradeValid)
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test fun proofVerifierRejectsManifestHashMismatchEvenWithValidCheckpointSignature() {
        val chain = EvidenceChain()
        chain.append(canonical(1L, ShieldEvent(type = "round_settlement", roundId = "r1", timestampMs = 10L), CaptureLayer.PRIME))
        val manifest = proofManifest(
            totalEvents = 1,
            chainedEvents = 1,
            completeRounds = 1,
            proofGrade = ProofGrade.P1_OBSERVATION,
            eventTypes = mapOf("round_settlement" to 1L),
            coverage = mapOf("complete" to 1L)
        )
        val originalBytes = ProofCoverageManifestCodec.encode(manifest)
        val signer = JcaCheckpointSigner.create()
        val checkpoint = signer.sign(
            chain.checkpoint(signer.signerId, 20L, sha256(originalBytes), manifest.proofGrade)
        )
        val modified = manifest.copy(explanation = "modified after signing")
        val result = EvidenceVerifier.verify(chain.snapshot(), checkpoint, modified, ProofCoverageManifestCodec.encode(modified))
        assertFalse(result.valid)
        assertTrue(result.signatureValid)
        assertFalse(result.coverageManifestValid)
        assertTrue(result.errors.any { it.contains("manifest hash mismatch") })
    }

    @Test fun proofVerifierForcesP0WhenNoCompleteRoundsExist() {
        val manifest = proofManifest(
            totalEvents = 0,
            chainedEvents = 0,
            completeRounds = 0,
            proofGrade = ProofGrade.P1_OBSERVATION,
            eventTypes = emptyMap(),
            coverage = emptyMap()
        )
        val bytes = ProofCoverageManifestCodec.encode(manifest)
        val signer = JcaCheckpointSigner.create()
        val chain = EvidenceChain()
        val checkpoint = signer.sign(chain.checkpoint(signer.signerId, 20L, sha256(bytes), manifest.proofGrade))
        val result = EvidenceVerifier.verify(emptyList(), checkpoint, manifest, bytes)
        assertFalse(result.valid)
        assertFalse(result.semanticGradeValid)
        assertTrue(result.errors.any { it.contains("requires P0") || it.contains("coverage limit P0") })
    }

    @Test fun captureGapCapsProofAtP1WithoutInvalidatingCryptographicSignature() {
        val chain = EvidenceChain()
        chain.append(canonical(1L, ShieldEvent(type = "round_settlement", roundId = "r1", timestampMs = 10L), CaptureLayer.PRIME))
        val manifest = proofManifest(
            totalEvents = 1,
            chainedEvents = 1,
            completeRounds = 1,
            captureGaps = 1,
            proofGrade = ProofGrade.P2_INCOMPATIBILITY,
            eventTypes = mapOf("round_settlement" to 1L),
            coverage = mapOf("complete" to 1L)
        )
        val bytes = ProofCoverageManifestCodec.encode(manifest)
        val signer = JcaCheckpointSigner.create()
        val checkpoint = signer.sign(chain.checkpoint(signer.signerId, 20L, sha256(bytes), manifest.proofGrade))
        val result = EvidenceVerifier.verify(chain.snapshot(), checkpoint, manifest, bytes)
        assertFalse(result.valid)
        assertTrue(result.signatureValid)
        assertTrue(result.errors.any { it.contains("coverage limit P1") })
    }

    private fun proofManifest(
        totalEvents: Long,
        chainedEvents: Long,
        completeRounds: Long,
        captureGaps: Long = 0,
        proofGrade: ProofGrade,
        eventTypes: Map<String, Long>,
        coverage: Map<String, Long>
    ) = ProofCoverageManifest(
        generatedAtMs = 10L,
        totalCanonicalEvents = totalEvents,
        chainedEvents = chainedEvents,
        completeRounds = completeRounds,
        partialRounds = 0,
        captureGaps = captureGaps,
        opaquePayloads = 0,
        decodedPayloads = 0,
        processResets = 0,
        rejectedCriticalEvents = 0,
        eventTypeCounts = eventTypes,
        coverageCounts = coverage,
        limitations = if (captureGaps > 0) setOf("capture_gaps_present") else emptySet(),
        proofGrade = proofGrade,
        explanation = "test proof manifest"
    )

    private fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(value).joinToString("") { "%02x".format(it) }

    private fun canonical(
        sequence: Long,
        event: ShieldEvent,
        layer: CaptureLayer,
        payloadHash: String = ""
    ) = CanonicalEvidence(
        sequence = sequence,
        sourceEventId = "event-$sequence",
        type = event.type,
        layer = layer,
        sessionId = "s",
        journeyId = "j",
        frameId = "top",
        documentId = "d",
        roundId = event.roundId,
        rulesVersion = "rules-1",
        requestId = "q$sequence",
        url = event.url,
        timestampMs = event.timestampMs,
        payloadKind = PayloadKind.JSON,
        payloadHash = payloadHash,
        capturedBytes = if (payloadHash.isBlank()) 0 else 16,
        originalBytes = if (payloadHash.isBlank()) 0 else 16,
        truncated = false,
        priority = EvidencePriority.CRITICAL,
        coverage = CoverageState.COMPLETE,
        analyzable = true,
        missingFields = emptySet(),
        websocket = null,
        attributes = emptyMap()
    )
}
