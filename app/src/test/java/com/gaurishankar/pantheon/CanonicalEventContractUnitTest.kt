package com.gaurishankar.pantheon

import com.gaurishankar.pantheon.proofshield.CanonicalEventTaxonomy
import com.gaurishankar.pantheon.proofshield.CaptureGapObserved
import com.gaurishankar.pantheon.proofshield.CoverageLimitation
import com.gaurishankar.pantheon.proofshield.EvidencePriority
import com.gaurishankar.pantheon.proofshield.FinancialRoundCompleted
import com.gaurishankar.pantheon.proofshield.RoundCandidateObserved
import com.gaurishankar.pantheon.proofshield.TelemetryObserved
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalEventContractUnitTest {
    @Test
    fun completeFinancialSpinIsCritical() {
        val canonical = ShieldEventEvidenceAdapter.canonicalize(
            ShieldEvent(
                type = "spin_observation",
                sourceEventId = "event-1",
                journeyId = "journey-1",
                roundId = "round-1",
                timestampMs = 100L,
                bet = 10.0,
                win = 25.0,
                valid = true
            ),
            journeyId = "journey-1",
            ring = ShieldRing.PRIME
        )
        assertTrue(canonical is FinancialRoundCompleted)
        assertEquals(EvidencePriority.CRITICAL, canonical.context.priority)
        assertFalse(canonical.context.limitations.contains(CoverageLimitation.MISSING_WAGER))
        assertFalse(canonical.context.limitations.contains(CoverageLimitation.MISSING_PAYOUT))
    }

    @Test
    fun domOnlyOutcomeRemainsIncompleteNormalObservation() {
        val canonical = ShieldEventEvidenceAdapter.canonicalize(
            ShieldEvent(
                type = "echo_outcome",
                sourceEventId = "event-2",
                journeyId = "journey-1",
                timestampMs = 200L,
                outcomeClass = "WIN",
                extractionConfidence = 0.25
            ),
            journeyId = "journey-1",
            ring = ShieldRing.ECHO
        )
        assertTrue(canonical is RoundCandidateObserved)
        assertEquals(EvidencePriority.NORMAL, canonical.context.priority)
        assertTrue(canonical.context.limitations.contains(CoverageLimitation.MISSING_ROUND_ID))
        assertTrue(canonical.context.limitations.contains(CoverageLimitation.MISSING_WAGER))
        assertTrue(canonical.context.limitations.contains(CoverageLimitation.MISSING_PAYOUT))
    }

    @Test
    fun telemetryFloodRemainsBoundedAndCannotStarveCriticalEvidence() {
        val ingress = ShieldEventIngress(criticalCapacity = 4, normalCapacity = 8, telemetryCapacity = 16)
        repeat(100_000) { index ->
            ingress.offer(ShieldEvent(type = "beacon_sample", sourceEventId = "telemetry-$index", timestampMs = index.toLong()))
        }

        val critical = ShieldEvent(
            type = "round_fact",
            sourceEventId = "critical-round",
            journeyId = "journey",
            roundId = "round-1",
            bet = 2.0,
            win = 4.0,
            valid = true,
            timestampMs = 100_001L
        )
        assertTrue(ingress.offer(critical))

        val snapshot = ingress.snapshot()
        assertEquals(16, snapshot.queuedTelemetry)
        assertEquals(1, snapshot.queuedCritical)
        assertEquals(99_984L, snapshot.telemetryShed)
        assertEquals(0L, snapshot.criticalRejected)
        assertTrue(snapshot.highWatermark <= 20)
        assertEquals("critical-round", ingress.take(10L)?.sourceEventId)
        ingress.close()
    }

    @Test
    fun captureGapIsCriticalAndUnknownTypeIsExplicitTelemetry() {
        val gap = ShieldEventEvidenceAdapter.canonicalize(
            ShieldEvent(type = "capture_gap", sourceEventId = "gap", reason = "frame inaccessible", timestampMs = 300L),
            journeyId = "journey-1",
            ring = ShieldRing.ECHO
        )
        assertTrue(gap is CaptureGapObserved)
        assertEquals(EvidencePriority.CRITICAL, gap.context.priority)

        val unknown = ShieldEventEvidenceAdapter.canonicalize(
            ShieldEvent(type = "future_unmapped_event", sourceEventId = "unknown", timestampMs = 400L),
            journeyId = "journey-1",
            ring = ShieldRing.BEACON
        )
        assertTrue(unknown is TelemetryObserved)
        assertTrue(unknown.context.limitations.contains(CoverageLimitation.UNKNOWN_EVENT_TYPE))
        assertEquals(EvidencePriority.TELEMETRY, CanonicalEventTaxonomy.priorityOfLegacyType("future_unmapped_event"))
    }
}
