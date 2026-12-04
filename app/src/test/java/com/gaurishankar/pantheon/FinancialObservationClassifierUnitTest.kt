package com.gaurishankar.pantheon

import com.gaurishankar.pantheon.proofshield.DecodedPayload
import com.gaurishankar.pantheon.proofshield.DecoderLevel
import com.gaurishankar.pantheon.proofshield.FinancialBucket
import com.gaurishankar.pantheon.proofshield.LakshmiFinancialClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FinancialObservationClassifierUnitTest {
    private val classifier = LakshmiFinancialClassifier()

    @Test
    fun completeTypedRoundIsRealRound() {
        val result = classifier.classify(
            ShieldEvent(type = "spin_observation", roundId = "r-1", bet = 10.0, win = 25.0, valid = true)
        )
        assertEquals(FinancialBucket.REAL_ROUND, result.bucket)
        assertTrue(result.missingFields.isEmpty())
    }

    @Test
    fun balanceSnapshotNeverBecomesRound() {
        val result = classifier.classify(
            ShieldEvent(type = "balance_update"),
            decoded(mapOf("walletBalance" to 5000.0, "bonus" to 100.0))
        )
        assertEquals(FinancialBucket.BALANCE_ONLY, result.bucket)
    }

    @Test
    fun configurationWithPositiveNumbersNeverBecomesPayout() {
        val result = classifier.classify(
            ShieldEvent(type = "http_response", category = "CONFIG"),
            decoded(mapOf("maxWin" to 5000, "rtp" to 96.0, "total" to 10000))
        )
        assertEquals(FinancialBucket.CONFIGURATION, result.bucket)
    }

    @Test
    fun domOutcomeIsOutcomeOnly() {
        val result = classifier.classify(ShieldEvent(type = "echo_outcome", outcomeClass = "WIN"))
        assertEquals(FinancialBucket.OUTCOME_ONLY, result.bucket)
        assertTrue(result.missingFields.containsAll(setOf("provider_round_id", "bet", "win")))
    }

    @Test
    fun missingRoundIdIsPartialEvenWithAmounts() {
        val result = classifier.classify(ShieldEvent(type = "spin_observation", bet = 1.0, win = 0.0, valid = true))
        assertEquals(FinancialBucket.PARTIAL_ROUND, result.bucket)
        assertTrue("provider_round_id" in result.missingFields)
    }

    @Test fun completeTypedRoundWinsOverIncidentalConfigFields() {
        val event = ShieldEvent(
            type = "spin_observation",
            roundId = "round-9",
            bet = 10.0,
            win = 15.0,
            valid = true
        )
        val decoded = decoded(mapOf("maxWin" to 10000, "featureFlags" to mapOf("bonus" to true)))

        assertEquals(FinancialBucket.REAL_ROUND, classifier.classify(event, decoded).bucket)
    }

    @Test fun rootStateKeepsNonFinancialCountersSeparate() {
        val store = ShieldStateStore()
        store.financialClassification(FinancialBucket.BALANCE_ONLY, 10L)
        store.financialClassification(FinancialBucket.CONFIGURATION, 11L)
        store.financialClassification(FinancialBucket.OUTCOME_ONLY, 12L)

        val state = store.snapshot()
        assertEquals(1, state.balanceUpdates)
        assertEquals(1, state.configurationObservations)
        assertEquals(1, state.outcomeOnlyObservations)
        assertEquals(0, state.completeRounds)
        assertEquals(0, state.partialRounds)
        assertEquals(null, state.observedRtp)
    }

    private fun decoded(structured: Any?) = DecodedPayload(
        sourceHash = "hash",
        originalBytes = 64,
        decodedBytes = 64,
        level = DecoderLevel.D1_STRUCTURED_TEXT,
        decoderPath = listOf("json"),
        structured = structured,
        text = null,
        confidence = 0.98,
        opaque = false,
        truncated = false,
        limitations = emptySet()
    )
}
