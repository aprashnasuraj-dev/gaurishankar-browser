package com.gaurishankar.pantheon

import com.gaurishankar.pantheon.proofshield.adaptive.AdapterEvidenceMetrics
import com.gaurishankar.pantheon.proofshield.adaptive.EndpointObservation
import com.gaurishankar.pantheon.proofshield.adaptive.ObservedPayloadFormat
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderAdaptiveRegistry
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderAdapterStatus
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderConfidenceModel
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderFingerprintKey
import com.gaurishankar.pantheon.shield.Chandra
import com.gaurishankar.pantheon.shield.Indra
import com.gaurishankar.pantheon.shield.Krishna
import com.gaurishankar.pantheon.shield.Lakshmi
import com.gaurishankar.pantheon.shield.Parvati
import com.gaurishankar.pantheon.shield.PantheonCore
import com.gaurishankar.pantheon.shield.Surya
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PantheonUnitTest {
    private val epoch = com.gaurishankar.pantheon.EvidenceEpoch("test", 1L, 0L, 300_000L)

    @Before
    fun resetParvati() {
        Parvati.resetForJourney(epoch)
        while (Parvati.pollNotification() != null) Unit
    }

    @Test
    fun indraProviderTagIsStableAndProviderAgnostic() {
        val indra = Indra()
        val first = indra.observe("https://alpha.example/api/game?lang=en&session=x", "j1")
        val second = indra.observe("https://alpha.example/api/game?session=y&lang=en", "j1")
        val third = indra.observe("https://beta.example/play", "j1")
        assertEquals(first.identity.tag, second.identity.tag)
        assertNotEquals(first.identity.tag, third.identity.tag)
        assertEquals("API", first.identity.family)
    }

    @Test
    fun suryaLearnsSchemaAndDetectsTypeOrKeyDriftWithinSixteenEntryLru() = runBlocking {
        val surya = Surya(16)
        val first = surya.observe("provider", "https://example.test/config", "{\"a\":1,\"b\":true}", false)
        val stable = surya.observe("provider", "https://example.test/config", "{\"a\":2,\"b\":false}", false)
        val drift = surya.observe("provider", "https://example.test/config", "{\"a\":\"two\",\"b\":false,\"admin\":true}", false)
        assertNotNull(first)
        assertTrue(first!!.baseline)
        assertTrue(stable!!.matched)
        assertFalse(drift!!.matched)
        repeat(40) { index -> surya.observe("provider", "https://example.test/config/item-$index", "{\"v\":$index}", false) }
        assertEquals(16, surya.size())
    }

    @Test
    fun chandraUsesFiftySampleMedianMadAndFlagsOutlierWithoutDelay() {
        val chandra = Chandra()
        repeat(12) { chandra.observe("p", "spin", 100L + (it % 2)) }
        val finding = chandra.observe("p", "spin", 500L)
        assertTrue(finding.anomaly)
        repeat(80) { chandra.observe("p", "spin", 101L) }
        assertEquals(1, chandra.modelCount())
    }

    @Test
    fun lakshmiDetectsFiveLossesInSevenAndKeepsRealRtp() {
        val logs = mutableListOf<String>()
        val lakshmi = Lakshmi(logs::add)
        var result = lakshmi.observe(1.0, 2.0, null, false)
        repeat(5) { result = lakshmi.observe(1.0, 0.0, null, false) }
        result = lakshmi.observe(1.0, 2.0, null, true)
        assertNotNull(result)
        assertTrue(result!!.burst5Of7)
        assertEquals(7, result!!.validRounds)
        assertEquals(1, logs.size)
        assertNull(result!!.observedRtpPercent)
    }

    @Test
    fun lakshmiNeverMixesDomOnlyOutcomesIntoFinancialRtp() {
        val lakshmi = Lakshmi()
        repeat(20) { lakshmi.observe(null, null, false, false) }
        val firstFinancial = lakshmi.observe(10.0, 20.0, null, false)
        assertNotNull(firstFinancial)
        assertEquals(1, firstFinancial!!.validRounds)
        assertNull(firstFinancial.observedRtpPercent)
        var mature = firstFinancial ?: error("financial observation missing")
        repeat(20) { mature = lakshmi.observe(1.0, 2.0, null, false)!! }
        assertEquals(200.0, mature.observedRtpPercent!!, 0.0001)
    }

    @Test
    fun krishnaRecordsAdjacencyWithoutClaimingNearMissAndKeepsOnlyOneHundredSnapshots() {
        val krishna = Krishna(100)
        val near = krishna.observe("{\"reels\":[[\"A\",\"A\",\"B\"],[\"C\",\"D\",\"E\"]]}")
        assertNotNull(near)
        assertTrue(near!!.adjacentSymbolSimilarity)
        repeat(130) { index -> krishna.observe("{\"symbols\":[\"S${index % 4}\",\"S${(index + 1) % 4}\",\"S${(index + 2) % 4}\"]}") }
        assertEquals(100, krishna.historySize())
    }

    @Test
    fun providerConfidenceCannotValidateFromEndpointTrafficAlone() {
        val metrics = AdapterEvidenceMetrics(
            endpointObservations = 10_000,
            repeatedEndpointObservations = 10_000
        )
        val confidence = ProviderConfidenceModel.calculate(metrics)
        assertEquals(0.10, confidence.overall, 0.0001)
        assertFalse(confidence.mandatoryValidationGatesPassed)
        assertEquals(ProviderAdapterStatus.OBSERVING, ProviderConfidenceModel.status(metrics, confidence))
    }

    @Test
    fun providerValidationRequiresIndependentEvidenceDimensions() {
        val metrics = AdapterEvidenceMetrics(
            endpointObservations = 80,
            repeatedEndpointObservations = 60,
            stableFieldObservations = 40,
            requestResponseCorrelations = 40,
            completeRounds = 20,
            reconciledRounds = 20,
            stableSchemaObservations = 20
        )
        val confidence = ProviderConfidenceModel.calculate(metrics)
        assertTrue(confidence.mandatoryValidationGatesPassed)
        assertTrue(confidence.overall >= 0.75)
        assertEquals(ProviderAdapterStatus.VALIDATED, ProviderConfidenceModel.status(metrics, confidence))

        val first = ProviderFingerprintKey("https://alpha.example", protocolSignature = "json-round-v1")
        val second = ProviderFingerprintKey("https://beta.example", protocolSignature = "json-round-v1")
        assertNotEquals(first.stableId(), second.stableId())
    }

    @Test
    fun adaptiveRegistryNormalizesRotatingIdsAndKeepsBoundedRevisionHistory() {
        val registry = ProviderAdaptiveRegistry(maxAdapters = 2, maxEndpointsPerAdapter = 2, maxRevisionsPerAdapter = 3)
        val key = ProviderFingerprintKey("https://alpha.example", protocolSignature = "json-v1")
        val first = registry.observeEndpoint(key, EndpointObservation("https://alpha.example/api/v2/spin/123456", "POST", ObservedPayloadFormat.JSON, true, 1L))
        val second = registry.observeEndpoint(key, EndpointObservation("https://alpha.example/api/v2/spin/987654", "POST", ObservedPayloadFormat.JSON, true, 2L))
        assertEquals(1, second.endpoints.size)
        assertEquals(2L, second.endpoints.values.single().observations)
        assertEquals(1L, second.metrics.repeatedEndpointObservations)
        assertTrue(second.version > first.version)

        repeat(8) { index ->
            registry.observeEndpoint(key, EndpointObservation("https://alpha.example/api/config/$index", "GET", ObservedPayloadFormat.JSON, false, 10L + index))
        }
        assertTrue(registry.adapter(second.id)!!.endpoints.size <= 2)
        assertEquals(3, registry.history(second.id).size)
    }

    @Test
    fun adaptiveRegistryIsBoundedAndRequiresReconciledRoundsForValidation() {
        val registry = ProviderAdaptiveRegistry(maxAdapters = 2)
        val a = ProviderFingerprintKey("https://a.example")
        val b = ProviderFingerprintKey("https://b.example")
        val c = ProviderFingerprintKey("https://c.example")
        val adapter = registry.observeEndpoint(a, EndpointObservation("https://a.example/spin", "POST", ObservedPayloadFormat.JSON, true, 1L))
        repeat(19) { index ->
            registry.observeEndpoint(a, EndpointObservation("https://a.example/spin", "POST", ObservedPayloadFormat.JSON, true, 2L + index))
        }
        repeat(20) { registry.recordSemanticEvidence(adapter.id, 1L, stableSchema = true, timestampMs = 30L + it) }
        repeat(20) { registry.recordRound(adapter.id, reconciled = true, timestampMs = 60L + it) }
        assertEquals(ProviderAdapterStatus.VALIDATED, registry.adapter(adapter.id)!!.status)

        registry.observeEndpoint(b, EndpointObservation("https://b.example/spin", timestampMs = 100L))
        registry.observeEndpoint(c, EndpointObservation("https://c.example/spin", timestampMs = 101L))
        assertEquals(2, registry.size())
        assertNull(registry.adapter(adapter.id))
    }

    @Test
    fun parvatiMaintainsBoundedNotifierQueueAndAtomicSnapshot() {
        repeat(20) { index ->
            Parvati.quality(PantheonCore.CHANDRA, 0.0f, "fixture-$index")
        }
        assertTrue(Parvati.state.value.confidenceScore < 0.50f)
        assertTrue(Parvati.notificationCount() <= 10)
        val snapshot = Parvati.state.value
        assertEquals(snapshot, Parvati.state.value)
    }
}
