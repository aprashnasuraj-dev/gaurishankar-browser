package com.gaurishankar.pantheon

import com.gaurishankar.pantheon.proofshield.DecodedPayload
import com.gaurishankar.pantheon.proofshield.DecoderLevel
import com.gaurishankar.pantheon.proofshield.RoundFact
import com.gaurishankar.pantheon.proofshield.adaptive.CanonicalField
import com.gaurishankar.pantheon.proofshield.adaptive.EndpointObservation
import com.gaurishankar.pantheon.proofshield.adaptive.FieldHypothesis
import com.gaurishankar.pantheon.proofshield.adaptive.InMemoryProviderAdapterStore
import com.gaurishankar.pantheon.proofshield.adaptive.ObservedPayloadFormat
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderAdaptiveLearner
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderAdaptiveRegistry
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderAdapterCodec
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderAdapterRevision
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderAdapterStatus
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderFingerprintKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderAdaptiveLearnerUnitTest {
    @Test
    fun navigationAndCorrelatedTransportBuildBoundedLearningStateWithoutValidation() {
        val learner = ProviderAdaptiveLearner(maxPendingRequests = 2)
        val navigation = learner.observeNavigation("https://alpha.example/game/start?token=secret", 1L)
        assertNotNull(navigation)
        assertEquals(ProviderAdapterStatus.OBSERVING, navigation!!.status)
        assertEquals(1, navigation.endpointPatterns)

        learner.observeEvent(
            ShieldEvent(type = "http_request", url = "https://alpha.example/api/spin/123456", requestId = "r1", timestampMs = 2L),
            null
        )
        val response = learner.observeEvent(
            ShieldEvent(type = "http_response", url = "https://alpha.example/api/spin/987654", requestId = "r1", payloadKind = "JSON", timestampMs = 3L),
            jsonPayload()
        )
        assertNotNull(response)
        assertTrue(ObservedPayloadFormat.JSON in response!!.formats)
        assertTrue(response.endpointPatterns <= 2)
        assertFalse(response.validationGatesPassed)
        assertNotEquals(ProviderAdapterStatus.VALIDATED, response.status)
    }

    @Test
    fun onlyBalanceReconciledRoundsAdvanceReconciliationEvidence() {
        val learner = ProviderAdaptiveLearner()
        learner.observeNavigation("https://alpha.example/game", 1L)
        val unreconciled = learner.recordRound(round("r1", before = null, after = null, timestamp = 2L))!!
        assertEquals(1L, unreconciled.completeRounds)
        assertEquals(0L, unreconciled.reconciledRounds)

        val reconciled = learner.recordRound(round("r2", before = 100.0, after = 95.0, timestamp = 3L))!!
        assertEquals(2L, reconciled.completeRounds)
        assertEquals(1L, reconciled.reconciledRounds)
        assertEquals(ProviderAdapterStatus.ROUND_CANDIDATE, reconciled.status)
        assertFalse(reconciled.validationGatesPassed)
    }

    @Test
    fun adapterCodecPreservesSemanticHypothesesSchemasAndRevisionHistory() {
        val registry = ProviderAdaptiveRegistry()
        val base = registry.observeEndpoint(
            ProviderFingerprintKey("https://alpha.example"),
            EndpointObservation(
                url = "https://alpha.example/api/spin/123456",
                method = "POST",
                format = ObservedPayloadFormat.JSON,
                requestResponseCorrelated = true,
                timestampMs = 5L
            )
        )
        val enriched = base.copy(
            fieldHypotheses = mapOf(
                CanonicalField.PAYOUT to FieldHypothesis(
                    path = "$.payload.prize",
                    canonicalField = CanonicalField.PAYOUT,
                    lexicalScore = 0.8,
                    typeScore = 1.0,
                    behavioralScore = 0.7,
                    reconciliationScore = 0.9,
                    observations = 12,
                    contradictions = 1,
                    confidence = 0.81
                )
            ),
            schemaTypes = mapOf("$.payload.prize" to "NUMBER"),
            revisionHistory = listOf(
                ProviderAdapterRevision(
                    version = 1,
                    status = ProviderAdapterStatus.OBSERVING,
                    overallConfidence = 0.2,
                    validationGatesPassed = false,
                    endpointPatterns = 1,
                    completeRounds = 0,
                    reconciledRounds = 0,
                    contradictions = 0,
                    criticalSchemaDrifts = 0,
                    lastSeenMs = 5,
                    reason = "fixture"
                )
            )
        )

        val decoded = ProviderAdapterCodec.decode(ProviderAdapterCodec.encode(listOf(enriched))).single()
        assertEquals("$.payload.prize", decoded.fieldHypotheses[CanonicalField.PAYOUT]!!.path)
        assertEquals("NUMBER", decoded.schemaTypes["$.payload.prize"])
        assertEquals("fixture", decoded.revisionHistory.single().reason)
    }

    @Test
    fun flushedRegistryReloadsBoundedAdapterKnowledge() {
        val store = InMemoryProviderAdapterStore()
        val firstRegistry = ProviderAdaptiveRegistry(store = store, flushEveryMutations = 100)
        val firstLearner = ProviderAdaptiveLearner(registry = firstRegistry)
        val learned = firstLearner.observeNavigation("https://alpha.example/game/123456", 1L)!!
        firstLearner.observeEvent(
            ShieldEvent(type = "http_response", url = "https://alpha.example/api/spin/987654", payloadKind = "JSON", timestampMs = 2L),
            jsonPayload()
        )
        assertTrue(firstLearner.flush().isSuccess)

        val reloaded = ProviderAdaptiveRegistry(store = store)
        assertNotNull(reloaded.adapter(learned.adapterId))
        assertTrue(reloaded.persistenceSnapshot().healthy)
        assertEquals(1, reloaded.persistenceSnapshot().persistedAdapters)
    }

    @Test
    fun journeyResetRemovesActiveContextButKeepsBoundedRegistryKnowledge() {
        val learner = ProviderAdaptiveLearner()
        val first = learner.observeNavigation("https://alpha.example/game", 1L)!!
        assertEquals(1, learner.registrySize())
        learner.resetJourney()
        assertEquals(null, learner.snapshot())
        assertEquals(1, learner.registrySize())
        val second = learner.observeNavigation("https://beta.example/game", 2L)!!
        assertNotEquals(first.adapterId, second.adapterId)
        assertEquals(2, learner.registrySize())
    }

    private fun jsonPayload() = DecodedPayload(
        sourceHash = "hash",
        originalBytes = 20,
        decodedBytes = 20,
        level = DecoderLevel.D1_STRUCTURED_TEXT,
        decoderPath = listOf("utf8-source", "json"),
        structured = mapOf("roundId" to "r1", "bet" to 10.0, "win" to 5.0),
        text = "{}",
        confidence = 0.98,
        opaque = false,
        truncated = false,
        limitations = emptySet()
    )

    private fun round(id: String, before: Double?, after: Double?, timestamp: Long) = RoundFact(
        sourceId = id,
        journeyId = "j1",
        providerId = "p1",
        gameId = "g1",
        gameVersion = "v1",
        rulesVersion = "rules1",
        roundId = id,
        timestampMs = timestamp,
        bet = 10.0,
        win = 5.0,
        balanceBefore = before,
        balanceAfter = after,
        mode = "base",
        reelSet = "",
        symbols = emptyList(),
        commitment = "",
        reveal = "",
        settlementId = "",
        confidence = 0.9,
        provenance = setOf("fixture")
    )
}
