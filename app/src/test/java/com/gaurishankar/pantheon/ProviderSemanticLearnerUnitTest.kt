package com.gaurishankar.pantheon

import com.gaurishankar.pantheon.proofshield.adaptive.CanonicalField
import com.gaurishankar.pantheon.proofshield.adaptive.EndpointObservation
import com.gaurishankar.pantheon.proofshield.adaptive.ObservedPayloadFormat
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderAdaptiveRegistry
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderAdapterStatus
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderFingerprintKey
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderSemanticLearner
import com.gaurishankar.pantheon.proofshield.adaptive.SchemaDriftSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderSemanticLearnerUnitTest {
    @Test
    fun correlatedRoundFieldsMapButConfigurationLikeAmountsDoNot() {
        val registry = ProviderAdaptiveRegistry()
        val adapter = registry.observeEndpoint(
            ProviderFingerprintKey("https://alpha.example"),
            EndpointObservation("https://alpha.example/api/spin/123456", "POST", ObservedPayloadFormat.JSON, true, 1L)
        )
        val observation = ProviderSemanticLearner().analyze(
            adapter,
            ShieldEvent(
                type = "http_response",
                url = "https://alpha.example/api/spin/987654",
                roundId = "r-1",
                bet = 10.0,
                win = 5.0,
                category = "ROUND",
                timestampMs = 2L
            ),
            mapOf(
                "roundId" to "r-1",
                "stake" to 10.0,
                "prize" to 5.0,
                "maxWin" to 10000.0,
                "prizePool" to 500000.0
            )
        )!!

        assertEquals("$.roundid", observation.hypotheses[CanonicalField.ROUND_ID]!!.path)
        assertEquals("$.stake", observation.hypotheses[CanonicalField.WAGER]!!.path)
        assertEquals("$.prize", observation.hypotheses[CanonicalField.PAYOUT]!!.path)
        assertFalse(observation.hypotheses.values.any { it.path.endsWith("maxWin") || it.path.endsWith("prizePool") })
    }

    @Test
    fun configurationContextNeverPromotesFinancialFields() {
        val registry = ProviderAdaptiveRegistry()
        val adapter = registry.observeEndpoint(
            ProviderFingerprintKey("https://alpha.example"),
            EndpointObservation("https://alpha.example/api/config", timestampMs = 1L)
        )
        val observation = ProviderSemanticLearner().analyze(
            adapter,
            ShieldEvent(type = "config_snapshot", url = "https://alpha.example/api/config", category = "CONFIG", timestampMs = 2L),
            mapOf("maxWin" to 10000, "balance" to 5000, "gameId" to "g1")
        )!!
        assertFalse(observation.hypotheses.keys.any { it in setOf(CanonicalField.WAGER, CanonicalField.PAYOUT, CanonicalField.BALANCE_BEFORE, CanonicalField.BALANCE_AFTER) })
        assertEquals("$.gameid", observation.hypotheses[CanonicalField.GAME_ID]!!.path)
    }

    @Test
    fun additiveSchemaChangeIsInformationalButFinancialTypeChangeIsCritical() {
        val registry = ProviderAdaptiveRegistry()
        val key = ProviderFingerprintKey("https://alpha.example")
        var adapter = registry.observeEndpoint(
            key,
            EndpointObservation("https://alpha.example/api/spin", "POST", ObservedPayloadFormat.JSON, true, 1L)
        )
        val learner = ProviderSemanticLearner()
        val event = ShieldEvent(type = "http_response", url = "https://alpha.example/api/spin", roundId = "r1", bet = 10.0, win = 5.0, category = "ROUND", timestampMs = 2L)
        val baseline = learner.analyze(adapter, event, mapOf("roundId" to "r1", "bet" to 10.0, "win" to 5.0))!!
        adapter = registry.recordSemanticObservation(adapter.id, baseline, 2L)!!

        val additive = learner.analyze(adapter, event.copy(timestampMs = 3L), mapOf("roundId" to "r1", "bet" to 10.0, "win" to 5.0, "theme" to "dark"))!!
        assertEquals(SchemaDriftSeverity.INFO, additive.drift.severity)
        assertTrue(additive.stableSchema)
        adapter = registry.recordSemanticObservation(adapter.id, additive, 3L)!!

        val critical = learner.analyze(adapter, event.copy(timestampMs = 4L), mapOf("roundId" to "r1", "bet" to 10.0, "win" to "5.0", "theme" to "dark"))!!
        assertEquals(SchemaDriftSeverity.CRITICAL, critical.drift.severity)
        assertFalse(critical.stableSchema)
        adapter = registry.recordSemanticObservation(adapter.id, critical, 4L)!!
        assertEquals(ProviderAdapterStatus.DRIFT_DETECTED, adapter.status)

        repeat(3) { index ->
            val stable = learner.analyze(
                adapter,
                event.copy(timestampMs = 5L + index),
                mapOf("roundId" to "r1", "bet" to 10.0, "win" to "5.0", "theme" to "dark")
            )!!
            adapter = registry.recordSemanticObservation(adapter.id, stable, 5L + index)!!
        }
        assertTrue(adapter.status != ProviderAdapterStatus.DRIFT_DETECTED)
    }
}
