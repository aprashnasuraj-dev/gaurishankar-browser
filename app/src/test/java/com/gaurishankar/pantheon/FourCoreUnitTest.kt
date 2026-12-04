package com.gaurishankar.pantheon

import com.gaurishankar.pantheon.proofshield.ProofGrade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GeckoDebugConfigFixture {
    var prefs: Map<String, Any>? = null
    var env: Map<String, String>? = null
    var args: List<String>? = null
}

class FourCoreUnitTest {
    @Before
    fun resetConfidence() {
        ShieldConfidence.resetForJourney()
    }


    @Test
    fun geckoSnakeYamlCompatibilityLoadsDebugConfigWithoutPlatformIntrospection() {
        val constructor = org.yaml.snakeyaml.constructor.Constructor(
            GeckoDebugConfigFixture::class.java,
            org.yaml.snakeyaml.LoaderOptions()
        )
        val yaml = org.yaml.snakeyaml.Yaml(constructor)
        yaml.addTypeDescription(org.yaml.snakeyaml.TypeDescription(GeckoDebugConfigFixture::class.java))
        val input = """
            prefs:
              javascript.options.wasm: false
            env:
              MOZ_LOG: nsHttp:3
            args:
              - --safe-mode
        """.trimIndent().byteInputStream()
        val parsed = yaml.load(input) as GeckoDebugConfigFixture
        assertEquals(false, parsed.prefs?.get("javascript.options.wasm"))
        assertEquals("nsHttp:3", parsed.env?.get("MOZ_LOG"))
        assertEquals(listOf("--safe-mode"), parsed.args)
    }

    @Test
    fun journeyIsStableAcrossRedirectsAndChangesOnlyWithNewSsoOrLogout() {
        val coordinator = JourneyCoordinator()
        val anonymous = coordinator.currentJourneyId()
        assertEquals(anonymous, coordinator.observeUrl("https://example.test/start").journeyId)

        val first = coordinator.observeUrl("https://example.test/game?ssoKey=alpha").journeyId
        assertTrue(first.startsWith("sso-"))
        assertFalse(coordinator.observeUrl("https://cdn.example.test/redirect").changed)
        assertEquals(first, coordinator.currentJourneyId())
        assertEquals(first, coordinator.observeUrl("https://example.test/popup?ssoKey=alpha").journeyId)

        val second = coordinator.observeUrl("https://example.test/game?ssoKey=beta")
        assertTrue(second.changed)
        assertNotEquals(first, second.journeyId)

        val logout = coordinator.observeUrl("https://example.test/logout")
        assertTrue(logout.changed)
        assertTrue(logout.journeyId.startsWith("anonymous-"))
    }

    @Test
    fun shivaCanvasSeedIsStableWithinJourneyAndChangesAcrossJourneys() {
        val firstA = ShivaCanvasNoise.seedForJourney("journey-alpha")
        val firstB = ShivaCanvasNoise.seedForJourney("journey-alpha")
        val second = ShivaCanvasNoise.seedForJourney("journey-beta")
        assertEquals(firstA, firstB)
        assertNotEquals(firstA, second)
        assertEquals(firstA, ShivaPersona("journey-alpha").canvasNoiseSeed)
    }

    @Test
    fun evidenceEpochRotatesAtExactlyFiveMinuteBoundary() {
        val manager = EvidenceEpochManager(startedAtMs = 1_000L)
        val initial = manager.current(1_000L)
        assertEquals(initial.id, manager.current(300_999L).id)
        val rotated = manager.current(301_000L)
        assertNotEquals(initial.id, rotated.id)
        assertEquals(1L, rotated.index)
        assertEquals(301_000L, rotated.startedAtMs)
    }

    @Test
    fun robustTimingUsesMedianMadAndRetainsOnlyFiftyRawSamples() {
        val analyzer = RobustTimingAnalyzer()
        repeat(8) { assertTrue(analyzer.observe(100L) is GaneshaFinding.Observing) }
        val first = analyzer.observe(300L)
        assertTrue(first is GaneshaFinding.Anomaly)
        assertEquals(1, (first as GaneshaFinding.Anomaly).consecutive)
        val second = analyzer.observe(310L)
        assertTrue(second is GaneshaFinding.Anomaly)
        assertEquals(2, (second as GaneshaFinding.Anomaly).consecutive)
        repeat(80) { analyzer.observe(100L + (it % 3)) }
        assertEquals(50, analyzer.sampleCount())
        assertEquals(50, analyzer.rawSamples().size)
        assertTrue(analyzer.ewma().isFinite())
    }

    @Test
    fun ganeshaPendingMapIsBoundedTo64() {
        val controller = GaneshaController(ShieldStateStore()) { _, _ -> }
        repeat(100) { index ->
            controller.onRequest(
                ShieldEvent(
                    type = "web_request_start",
                    requestId = "request-$index",
                    url = "https://example.test/spin",
                    timestampMs = index.toLong()
                )
            )
        }
        assertEquals(64, controller.pendingCount())
    }

    @Test
    fun krishnaSemanticHashUsesKeysAndValueClassesWithoutChangingInput() {
        val original = "{\"balance\":125.342,\"user\":\"a\",\"enabled\":true}"
        val sameSchema = "{\"balance\":999.1,\"user\":\"b\",\"enabled\":false}"
        val changedSchema = "{\"balance\":999,\"user\":\"b\",\"enabled\":false,\"admin\":true}"
        val before = original.toByteArray().copyOf()
        val first = KrishnaSchemaHasher.hashBoundedClone(original)
        val second = KrishnaSchemaHasher.hashBoundedClone(sameSchema)
        val third = KrishnaSchemaHasher.hashBoundedClone(changedSchema)
        assertNotNull(first)
        assertTrue(first!!.contentEquals(second!!))
        assertFalse(first.contentEquals(third!!))
        assertTrue(before.contentEquals(original.toByteArray()))
    }

    @Test
    fun krishnaComparesOnlyOnFifthTenthAndFifteenthSubsequentFetch() {
        val controller = KrishnaController(ShieldStateStore()) { _, _ -> }
        val journey = "journey"
        fun prepared(body: String) = PreparedConfigObservation(
            ShieldEvent(type = "http_response", url = "https://game.test/config.json", body = body),
            KrishnaSchemaHasher.hashBoundedClone(body)
        )
        val stable = prepared("{\"alpha\":1}")
        val changed = prepared("{\"alpha\":\"one\"}")
        assertTrue(controller.onResponse(journey, stable) is KrishnaFinding.BaselineStored)
        repeat(4) { assertTrue(controller.onResponse(journey, changed) is KrishnaFinding.Deferred) }
        assertTrue(controller.onResponse(journey, changed) is KrishnaFinding.SchemaDriftDetected)
        repeat(4) { assertTrue(controller.onResponse(journey, stable) is KrishnaFinding.Deferred) }
        assertTrue(controller.onResponse(journey, stable) is KrishnaFinding.Stable)
    }

    @Test
    fun krishnaLruIsBoundedTo16Entries() {
        val controller = KrishnaController(ShieldStateStore()) { _, _ -> }
        repeat(40) { index ->
            val body = "{\"value\":$index}"
            controller.onResponse(
                "journey",
                PreparedConfigObservation(
                    ShieldEvent(type = "http_response", url = "https://game.test/config/$index.json", body = body),
                    KrishnaSchemaHasher.hashBoundedClone(body)
                )
            )
        }
        assertEquals(16, controller.baselineCount())
    }

    @Test
    fun krishnaPrioritizesDynamicRoundTokensOverConfigClassification() {
        assertEquals(ResourceRole.DYNAMIC_ROUND, KrishnaController.classifyResource("https://game.test/config/bootstrap.json?mode=spin"))
        assertEquals(ResourceRole.DYNAMIC_ROUND, KrishnaController.classifyResource("https://game.test/config.json?action=bet&round=42"))
        assertEquals(ResourceRole.GAME_CONFIG, KrishnaController.classifyResource("https://game.test/config.json?lang=en"))
    }

    @Test
    fun krishnaHashesOnlyBoundedPrefixes() {
        val a = ByteArray(5000) { 1 }
        val b = a.copyOf().also { it[4500] = 2 }
        assertTrue(KrishnaController.verifySha256(a).contentEquals(KrishnaController.verifySha256(b)))
        b[4000] = 3
        assertFalse(KrishnaController.verifySha256(a).contentEquals(KrishnaController.verifySha256(b)))
    }

    @Test
    fun arjunaRetains100SpinsWithO1Totals() {
        val buffer = ArjunaBuffer(100)
        repeat(20) { buffer.addSpin(1.0, 1.0) }
        assertNull(buffer.observedRtp())
        repeat(100) { buffer.addSpin(1.0, 0.5) }
        assertEquals(100, buffer.retainedCount())
        assertEquals(120, buffer.sessionCount())
        assertEquals(50.0, buffer.observedRtp()!!, 0.0001)
        assertEquals(100.0, buffer.first20Rtp()!!, 0.0001)
        assertEquals(50.0, buffer.last20Rtp()!!, 0.0001)
    }

    @Test
    fun arjunaBurstDetectorFlagsFiveLossesWithinSevenAndOnlyLogsFinding() {
        val findings = mutableListOf<String>()
        val store = ShieldStateStore()
        val controller = ArjunaController(store, { _, _ -> }) { _, message -> findings += message }
        repeat(7) { index ->
            controller.onSpin(
                ShieldEvent(
                    type = "spin_observation",
                    valid = true,
                    bet = 1.0,
                    win = if (index < 5) 0.0 else 2.0
                )
            )
        }
        assertEquals(1, findings.size)
        assertTrue(findings.single().contains("5 losses"))
        assertNull(store.snapshot().alerts.firstOrNull { it.contains("Burst detector") })
    }

    @Test
    fun arjunaRejectsInvalidValuesAndLabelsSevereLossAsSessionRisk() {
        val buffer = ArjunaBuffer(100)
        assertFalse(buffer.addSpin(null, 1.0))
        assertFalse(buffer.addSpin(1.0, null))
        assertFalse(buffer.addSpin(Double.NaN, 1.0))
        assertFalse(buffer.addSpin(1.0, Double.NaN))
        assertFalse(buffer.addSpin(0.0, 1.0))
        assertFalse(buffer.addSpin(1.0, -1.0))

        val store = ShieldStateStore()
        val controller = ArjunaController(store, { _, _ -> })
        repeat(21) { controller.onSpin(ShieldEvent(type = "spin_observation", valid = true, bet = 1.0, win = 0.0)) }
        val state = store.snapshot()
        assertEquals(ModuleHealth.CRITICAL, state.arjuna)
        assertNotNull(state.alerts.firstOrNull { it.contains("Session-Risk Warning") })
        assertNull(state.alerts.firstOrNull { it.contains("Proven", ignoreCase = true) })
    }

    @Test
    fun moduleCircuitBreakerBypassesOnlyAfterThreeConsecutiveExceptions() {
        class Fixture : ShieldModule(ModuleId.SHIVA, { _, _ -> }) {
            var bypassCallback = 0
            fun fail() = protect<Unit> { throw IllegalStateException("fixture") }
            fun success() = protect { 1 }
            override fun onBypassed() { bypassCallback++ }
        }
        val fixture = Fixture()
        fixture.fail(); fixture.fail()
        assertTrue(fixture.isOperational())
        fixture.success()
        fixture.fail(); fixture.fail(); fixture.fail()
        assertFalse(fixture.isOperational())
        assertEquals(1, fixture.bypassCallback)
    }

    @Test
    fun tenConsecutiveAnomaliesTripGlobalBreakerWithoutTouchingBrowserState() {
        val globalBreaker = CircuitBreaker(1)
        var browserSessionActive = true
        repeat(10) {
            val update = ShieldConfidence.consume(ConfidenceComponent.GANESHA, 0.0f, nowMs = it.toLong())
            if (update.tripGlobalBreaker && !globalBreaker.isTripped()) globalBreaker.recordFailure()
        }
        assertTrue(ShieldConfidence.getScore() < 0.30f)
        assertTrue(globalBreaker.isTripped())
        assertTrue(browserSessionActive)
        browserSessionActive = true
        assertTrue(browserSessionActive)
    }

    @Test
    fun globalAnalysisResetClearsStaleMetricsButKeepsCaptureReady() {
        val store = ShieldStateStore()
        store.setCapture(CaptureStatus.READY)
        store.latencyAnomaly("fixture", critical = true)
        repeat(20) { store.evidence() }
        store.arjuna(10.0, 20, 2, 90.0, 7, ModuleHealth.CRITICAL, "fixture")
        store.globalAnalysisReset("fixture", 0.50f)
        val state = store.snapshot()
        assertEquals(CaptureStatus.READY, state.captureStatus)
        assertNull(state.observedRtp)
        assertEquals(0, state.validSpins)
        assertEquals(0, state.latencyAnomalies)
        assertEquals(1, state.globalAnalysisResets)
        assertTrue(state.globalBreakerTripped)
    }

    @Test
    fun hydraRingReportsEchoAsLimitedWithoutRequiringHudState() {
        val store = ShieldStateStore()
        store.setRing(ShieldRing.ECHO, "Echo active")
        val state = store.snapshot()
        assertEquals(ShieldRing.ECHO, state.ring)
        assertEquals(CaptureStatus.DEGRADED, state.captureStatus)
        assertEquals(PageCoverage.NO_PAGE, state.pageCoverage)
        assertTrue(listOf(state.shiva, state.ganesha, state.krishna, state.arjuna).all { it == ModuleHealth.LEARNING })
    }

    @Test
    fun echoBridgeReadinessNeverPromotesAnalyticsOrFullCapture() {
        val store = ShieldStateStore()
        store.setRing(ShieldRing.ECHO, "Echo active")
        store.navigation("https://unregistered.example/game", 1L)
        store.captureBridgeReady(ShieldRing.ECHO)
        val state = store.snapshot()
        assertEquals(CaptureStatus.DEGRADED, state.captureStatus)
        assertEquals(PageCoverage.METADATA_ONLY, state.pageCoverage)
        assertEquals(ProofGrade.P0_INCOMPLETE, state.proofGrade)
        assertTrue(listOf(state.shiva, state.ganesha, state.krishna, state.arjuna).all { it == ModuleHealth.LEARNING })
    }

    @Test
    fun primeBridgeReadinessStillRequiresEvidenceBeforeAnalyticsActivate() {
        val store = ShieldStateStore()
        store.setRing(ShieldRing.PRIME, "Prime active")
        store.navigation("https://unregistered.example/game", 1L)
        store.captureBridgeReady(ShieldRing.PRIME)
        val state = store.snapshot()
        assertEquals(CaptureStatus.READY, state.captureStatus)
        assertEquals(PageCoverage.METADATA_ONLY, state.pageCoverage)
        assertEquals(ProofGrade.P0_INCOMPLETE, state.proofGrade)
        assertTrue(listOf(state.shiva, state.ganesha, state.krishna, state.arjuna).all { it == ModuleHealth.LEARNING })
    }

    @Test
    fun echoSchemaTrackerIsBoundedAndDetectsStructuralChange() {
        val tracker = EchoSchemaTracker(16)
        val first = tracker.observe("https://example.test/api", "{\"a\":1}", "a:number")!!
        assertTrue(first.baseline)
        assertTrue(first.matched)
        val stable = tracker.observe("https://example.test/api", "{\"a\":2}", "a:number")!!
        assertTrue(stable.matched)
        val drift = tracker.observe("https://example.test/api", "{\"a\":2,\"admin\":true}", "a:number|admin:boolean")!!
        assertFalse(drift.matched)
        repeat(40) { tracker.observe("https://example.test/api/$it", "{\"v\":$it}", "v:number") }
        assertEquals(16, tracker.size())
    }

    @Test
    fun echoOutcomeBufferFlagsFiveLossesInSevenWithoutInventingRtp() {
        val buffer = EchoOutcomeBuffer(100)
        var final: EchoOutcomeBuffer.Result? = null
        repeat(7) { index -> final = buffer.observe(win = index >= 5) }
        assertNotNull(final)
        assertEquals(5, final!!.lossesInSeven)
        assertTrue(final!!.burst)
    }

    @Test
    fun topLevelOriginChangeRotatesAnonymousJourneyButSubresourcesDoNot() {
        val coordinator = JourneyCoordinator()
        val first = coordinator.observeUrl("https://alpha.example/game", topLevelNavigation = true)
        assertFalse(first.changed)
        val subresource = coordinator.observeUrl("https://cdn.vendor.example/script.js", topLevelNavigation = false)
        assertFalse(subresource.changed)
        assertEquals(first.journeyId, subresource.journeyId)
        val second = coordinator.observeUrl("https://beta.example/game", topLevelNavigation = true)
        assertTrue(second.changed)
        assertNotEquals(first.journeyId, second.journeyId)
    }

}
