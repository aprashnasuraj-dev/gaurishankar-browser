package com.gaurishankar.pantheon

import android.content.Context
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import com.gaurishankar.pantheon.shield.PantheonBridge
import com.gaurishankar.pantheon.proofshield.EvidenceBus
import com.gaurishankar.pantheon.proofshield.EvidenceBusSnapshot
import com.gaurishankar.pantheon.proofshield.FraudIntelligenceEngine
import com.gaurishankar.pantheon.proofshield.GenericRoundAssembler
import com.gaurishankar.pantheon.proofshield.FinancialBucket
import com.gaurishankar.pantheon.proofshield.LakshmiFinancialClassifier
import com.gaurishankar.pantheon.proofshield.RoundFact
import com.gaurishankar.pantheon.proofshield.PayloadDecoder
import com.gaurishankar.pantheon.proofshield.ProofGrade
import com.gaurishankar.pantheon.proofshield.ShieldCircuitState
import com.gaurishankar.pantheon.proofshield.ShieldId
import com.gaurishankar.pantheon.proofshield.ShieldEventSanitizer
import com.gaurishankar.pantheon.proofshield.adaptive.AndroidEncryptedProviderAdapterStore
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderAdaptiveLearner
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderAdaptiveRegistry
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderAdapterStatus
import com.gaurishankar.pantheon.proofshield.evasion.EvasionFusionEngine
import com.gaurishankar.pantheon.proofshield.evasion.FusionFinding
import com.gaurishankar.pantheon.proofshield.evasion.FusionSeverity
import com.gaurishankar.pantheon.proofcore.AndroidKeystoreCheckpointSigner
import com.gaurishankar.pantheon.proofcore.CriticalEvidenceJournal
import com.gaurishankar.pantheon.proofcore.ProofCheckpointExport
import com.gaurishankar.pantheon.proofcore.ProofCoreCoordinator
import com.gaurishankar.pantheon.proofcore.ProofCoreSnapshot
import com.gaurishankar.pantheon.proofcore.ProofCoverageManifest
import com.gaurishankar.pantheon.proofcore.ProofCoverageManifestCodec
import com.gaurishankar.pantheon.userprotection.ProtectionAction
import com.gaurishankar.pantheon.userprotection.ProtectionSettings
import com.gaurishankar.pantheon.userprotection.ProtectionSnapshot
import com.gaurishankar.pantheon.userprotection.UserProtectionManager

class ShieldCoordinator(context: Context) {
    private val epochs = EvidenceEpochManager()
    val stateStore = ShieldStateStore(epochs)
    private val journey = JourneyCoordinator()
    private val logger = RotatingShieldLog(context.applicationContext, epochs)
    private val pantheon = PantheonBridge(logger, epochs)
    private val proofJournal = CriticalEvidenceJournal.forApplication(context.applicationContext)
    private val proofCore = ProofCoreCoordinator(queueCapacity = 512, journal = proofJournal)
    private val evidenceBus = EvidenceBus(initialSequence = proofCore.lastEvidenceSequence())
    private val evasionFusion = EvasionFusionEngine()
    private val payloadDecoder = PayloadDecoder()
    private val roundAssembler = GenericRoundAssembler()
    private val financialClassifier = LakshmiFinancialClassifier()
    private val fraudIntelligence = FraudIntelligenceEngine()
    private val providerLearner = ProviderAdaptiveLearner(
        registry = ProviderAdaptiveRegistry(store = AndroidEncryptedProviderAdapterStore(context.applicationContext))
    )
    private val proofSigner by lazy { AndroidKeystoreCheckpointSigner() }
    private val userProtection = UserProtectionManager(context.applicationContext)
    @Volatile private var protectionListener: ((ProtectionAction) -> Unit)? = null
    private val errorSink: (ModuleId, Throwable) -> Unit = { module, error -> logger.record(module, error) }
    private val shiva = ShivaController(stateStore, errorSink)
    private val ganesha = GaneshaController(stateStore, errorSink)
    private val krishna = KrishnaController(stateStore, errorSink)
    private val arjuna = ArjunaController(stateStore, errorSink, logger::recordFinding)
    private val echoSchemas = EchoSchemaTracker(16)
    private val echoOutcomes = EchoOutcomeBuffer(100)
    private val scope = CoroutineScope(SupervisorJob() + ShieldDispatchers.analysis)
    private val ingress = ShieldEventIngress()
    private val globalCircuitBreaker = CircuitBreaker(1)
    private val resetInProgress = AtomicBoolean(false)
    private val captureUserEnabled = AtomicBoolean(true)
    private val activeMutations = AtomicInteger(0)
    private val systemRevision = AtomicLong(0L)
    private val systemMutationMutex = Mutex()
    private val echoRequestSequence = AtomicLong(0L)
    private var completeRoundCount = 0
    private var totalWager = 0.0
    private var totalReturn = 0.0

    init {
        epochs.start { epoch -> logger.recordSystem("Epoch:${epoch.id} rotated at index ${epoch.index}") }
        scope.launch {
            while (isActive) {
                val event = ingress.take() ?: continue
                serializedSystemMutation {
                    try {
                        stateStore.ingress(ingress.snapshot())
                        process(event)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (oom: OutOfMemoryError) {
                        activateRing(ShieldRing.BEACON, "Analysis memory pressure; Beacon ring remains active")
                        logger.recordSystem("Analysis stopped after memory pressure; browser engine was untouched.")
                    } catch (fatal: Throwable) {
                        activateRing(ShieldRing.BEACON, "Analysis worker recovered to Beacon: ${fatal.javaClass.simpleName}")
                        logger.recordSystem("Analysis worker failure: ${fatal.message}")
                    }
                }
            }
        }
    }

    fun submit(message: JSONObject): Boolean = parseBounded(message)?.let(::enqueue) ?: false

    fun submitEcho(message: JSONObject): Boolean {
        val type = message.optString("type").take(64)
        if (type.isBlank()) return false
        val outcomeClass = when {
            message.optString("outcomeClass").isNotBlank() -> message.optString("outcomeClass").uppercase().take(16)
            message.has("win") && !message.isNull("win") -> if (message.optBoolean("win", false)) "WIN" else "LOSS"
            else -> "UNKNOWN"
        }
        val event = ShieldEvent(
            type = type,
            sourceEventId = message.optString("sourceEventId").take(192),
            url = message.optString("url").take(4096),
            requestId = message.optString("requestId").take(128).ifBlank { "echo-${echoRequestSequence.incrementAndGet()}" },
            sessionId = message.optString("sessionId").take(160),
            journeyId = message.optString("journeyId").take(160),
            frameId = message.optString("frameId").take(160),
            documentId = message.optString("documentId").take(160),
            roundId = message.optString("roundId").take(160),
            rulesVersion = message.optString("rulesVersion").take(160),
            category = message.optString("category").take(32),
            durationMs = message.optLong("durationMs", -1L).coerceIn(-1L, 300_000L),
            timestampMs = message.optLong("timestampMs", System.currentTimeMillis()).coerceAtLeast(0L),
            body = message.optString("body").take(16 * 1024).ifBlank { null },
            captureLimited = message.optBoolean("captureLimited", false),
            captureUnavailable = message.optBoolean("captureUnavailable", false),
            valid = message.optBoolean("valid", true),
            reason = message.optString("text", message.optString("reason")).take(240),
            bet = message.optNullableDouble("betAmount"),
            win = message.optNullableDouble("winAmount"),
            outcomeClass = outcomeClass,
            extractionConfidence = message.optDouble("extractionConfidence", 0.35).takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.35,
            api = message.optString("fingerprint", message.optString("schema")).take(4096),
            payloadKind = message.optString("payloadKind", if (message.has("body")) "TEXT" else "METADATA_ONLY").take(32),
            websocketDirection = message.optString("websocketDirection").take(32),
            websocketOpcode = message.optInt("websocketOpcode", -1).coerceIn(-1, 15),
            websocketPayloadLength = message.optInt("websocketPayloadLength", 0).coerceAtLeast(0),
            websocketPayloadHash = message.optString("websocketPayloadHash").take(128),
            websocketHashedBytes = message.optInt("websocketHashedBytes", 0).coerceAtLeast(0),
            websocketHashComplete = message.optBoolean("websocketHashComplete", false),
            sensitiveRedacted = message.optBoolean("sensitiveRedacted", false)
        )
        return enqueue(event)
    }

    fun observeNavigation(url: String) {
        enqueue(ShieldEvent(type = "navigation", url = url, timestampMs = System.currentTimeMillis()))
    }

    fun activateRing(ring: ShieldRing, message: String) {
        scope.launch {
            serializedSystemMutation {
                stateStore.setRing(ring, message)
                logger.recordSystem("Pantheon ring=${ring.name}: ${message.take(180)}")
                pantheon.updateRing(ring, message)
                val component = when (ring) {
                ShieldRing.PRIME -> ConfidenceComponent.SHIVA
                ShieldRing.ECHO -> ConfidenceComponent.ECHO
                ShieldRing.BEACON -> ConfidenceComponent.BEACON
            }
            val engineOnlyQuality = when (ring) {
                ShieldRing.PRIME -> 0.65f
                ShieldRing.ECHO -> 0.50f
                ShieldRing.BEACON -> 0.35f
            }
                applyConfidence(component, engineOnlyQuality, "engine ring available; evidence readiness pending")
            }
        }
    }

    fun activateBeacon() {
        scope.launch {
            serializedSystemMutation {
                if (stateStore.snapshot().ring == ShieldRing.BEACON) stateStore.setRing(ShieldRing.BEACON, "Beacon system monitor active")
            }
        }
    }

    fun markExtensionReady() {
        scope.launch {
            serializedSystemMutation {
                stateStore.captureBridgeReady(ShieldRing.PRIME)
                shiva.onExtensionReady()
                applyConfidence(ConfidenceComponent.SHIVA, 0.75f, "Prime capture bridge ready; analytical readiness pending evidence")
            }
        }
    }

    fun markPrimeObservationUnavailable(reason: String) {
        scope.launch {
            serializedSystemMutation {
                stateStore.setCapture(CaptureStatus.DEGRADED)
                stateStore.alert("Prime observation unavailable; browsing remains available with limited coverage: ${reason.take(150)}")
                applyConfidence(ConfidenceComponent.SHIVA, 0.25f, "Prime observation unavailable")
            }
        }
    }

    fun recordEngineStage(stage: String, message: String = "") {
        trackedSystemMutation { stateStore.engineStage(stage, message) }
    }

    fun recordEngineFailure(stage: String, error: Throwable) {
        val summary = "${error.javaClass.name}: ${error.message.orEmpty()}"
        trackedSystemMutation { stateStore.engineFailure(stage, summary) }
        logger.recordSystem("Engine failure stage=$stage $summary")
        enqueue(ShieldEvent(
            type = "engine_failure",
            reason = "$stage|$summary",
            timestampMs = System.currentTimeMillis(),
            captureUnavailable = true
        ))
    }

    fun requestPersona(callback: (JSONObject) -> Unit) {
        scope.launch {
            val journeyId = journey.currentJourneyId()
            val persona = shiva.personaFor(journeyId) ?: ShivaPersona(journeyId)
            callback(JSONObject().apply {
                put("journeyId", persona.journeyId)
                put("hardwareConcurrency", persona.hardwareConcurrency)
                put("deviceMemoryBucket", persona.deviceMemoryBucket)
                put("platformFamily", persona.platformFamily)
                put("screenBucket", persona.screenBucket)
                put("timezoneBucket", persona.timezoneBucket)
                put("webglRenderer", persona.webglRenderer)
                put("webglVendor", persona.webglVendor)
                put("canvasNoiseSeed", persona.canvasNoiseSeed)
            })
        }
    }

    fun observeEchoRequestStructure(url: String, method: String, headerNames: List<String>) {
        val structure = "$method|${headerNames.sorted().joinToString(",")}".take(2048)
        enqueue(ShieldEvent(type = "echo_request_structure", url = url, api = structure, timestampMs = System.currentTimeMillis()))
    }

    fun observeEchoLatency(url: String, durationMs: Long) {
        enqueue(ShieldEvent(type = "echo_latency", url = url, durationMs = durationMs, timestampMs = System.currentTimeMillis()))
    }

    fun observeEchoRedirectBurst(count: Int, windowMs: Long) {
        enqueue(ShieldEvent(type = "echo_redirect_burst", reason = "$count redirects in ${windowMs}ms", timestampMs = System.currentTimeMillis()))
    }

    fun observeEchoFailure(reason: String) {
        enqueue(ShieldEvent(type = "echo_failure", reason = reason, timestampMs = System.currentTimeMillis()))
    }

    fun observeEchoDiagnostic(message: String) {
        logger.recordSystem("Echo diagnostic: ${message.take(180)}")
    }

    fun observeBeacon(networkDeltaBytes: Long, batteryPercent: Int, touchRegularity: Float) {
        scope.launch {
            serializedSystemMutation {
                stateStore.beaconSample(networkDeltaBytes, batteryPercent, touchRegularity)
                val quality = when {
                    batteryPercent !in 0..100 -> 0.55f
                    touchRegularity < 0.05f && stateStore.snapshot().beaconSamples > 8 -> 0.45f
                    else -> 0.85f
                }
                applyConfidence(ConfidenceComponent.BEACON, quality, "Beacon sample")
            }
        }
    }

    fun isGlobalBreakerTripped(): Boolean = globalCircuitBreaker.isTripped()

    fun evidenceBusSnapshot(): EvidenceBusSnapshot = evidenceBus.snapshot()
    fun ingressSnapshot(): ShieldEventIngress.Snapshot = ingress.snapshot()


    /**
     * Revision-checked cross-subsystem snapshot. It retries when analysis mutates state during the
     * read and also confirms that the asynchronous ProofCore chain did not move mid-capture.
     */
    fun systemSnapshot(maxAttempts: Int = 4): ShieldSystemSnapshot {
        var fallback: ShieldSystemSnapshot? = null
        repeat(maxAttempts.coerceIn(1, 8)) {
            val before = systemRevision.get()
            if (before and 1L != 0L || activeMutations.get() > 0) {
                Thread.yield()
                return@repeat
            }
            val proofBefore = proofCore.snapshot()
            val capturedAtMs = System.currentTimeMillis()
            val candidate = ShieldSystemSnapshot(
                capturedAtMs = capturedAtMs,
                revision = before,
                consistent = false,
                root = stateStore.snapshot(),
                ingress = ingress.snapshot(),
                evidenceBus = evidenceBus.snapshot(),
                proofCore = proofBefore,
                protection = userProtection.snapshot(capturedAtMs),
                operational = shieldOperationalSnapshot(),
                circuits = shieldCircuitSnapshot()
            )
            val proofAfter = proofCore.snapshot()
            val after = systemRevision.get()
            val proofStable = proofBefore.chainedEvents == proofAfter.chainedEvents &&
                proofBefore.pendingEvents == proofAfter.pendingEvents &&
                proofBefore.chainHead == proofAfter.chainHead
            val stable = before == after && after and 1L == 0L && activeMutations.get() == 0 && proofStable
            val result = candidate.copy(consistent = stable, revision = after, proofCore = proofAfter)
            if (stable) return result
            fallback = result
        }
        val capturedAtMs = System.currentTimeMillis()
        return fallback ?: ShieldSystemSnapshot(
            capturedAtMs = capturedAtMs,
            revision = systemRevision.get(),
            consistent = false,
            root = stateStore.snapshot(),
            ingress = ingress.snapshot(),
            evidenceBus = evidenceBus.snapshot(),
            proofCore = proofCore.snapshot(),
            protection = userProtection.snapshot(capturedAtMs),
            operational = shieldOperationalSnapshot(),
            circuits = shieldCircuitSnapshot()
        )
    }

    fun proofCoreSnapshot(): ProofCoreSnapshot = proofCore.snapshot()

    fun shieldCircuitSnapshot(): List<ShieldCircuitState> = pantheon.circuitSnapshot()

    fun shieldOperationalSnapshot(): Map<ShieldId, Boolean> {
        val pantheonState = pantheon.circuitSnapshot().associate { it.shield to !it.bypassed }
        return mapOf(
            ShieldId.SHIVA to shiva.isOperational(),
            ShieldId.INDRA to (pantheonState[ShieldId.INDRA] ?: true),
            ShieldId.GANESHA to ganesha.isOperational(),
            ShieldId.CHANDRA to (pantheonState[ShieldId.CHANDRA] ?: true),
            ShieldId.SURYA to (pantheonState[ShieldId.SURYA] ?: true),
            ShieldId.KRISHNA to (pantheonState[ShieldId.KRISHNA] ?: true),
            ShieldId.LAKSHMI to (pantheonState[ShieldId.LAKSHMI] ?: true),
            ShieldId.ARJUNA to arjuna.isOperational(),
            ShieldId.PARVATI to (pantheonState[ShieldId.PARVATI] ?: true)
        )
    }

    fun protectionSnapshot(nowMs: Long = System.currentTimeMillis()): ProtectionSnapshot = userProtection.snapshot(nowMs)
    fun protectionSettings(): ProtectionSettings = userProtection.settings()
    fun updateProtectionSettings(settings: ProtectionSettings) = trackedSystemMutation { userProtection.update(settings) }
    fun setProtectionActionListener(listener: ((ProtectionAction) -> Unit)?) { protectionListener = listener }
    fun isNavigationAllowed(url: String, nowMs: Long = System.currentTimeMillis()): Boolean = userProtection.navigationAllowed(url, nowMs)
    fun pauseAndCoolOff(reason: String = "User requested pause") {
        val action = trackedSystemMutation { userProtection.pause(System.currentTimeMillis(), reason) }
        dispatchProtection(action)
    }


    fun createSignedProofCheckpoint(callback: (Result<ProofCheckpointExport>) -> Unit) {
        scope.launch {
            val result = systemMutationMutex.withLock {
                beginSystemMutation()
                try {
                    withContext(ShieldDispatchers.io) {
                        runCatching {
                    val root = stateStore.snapshot()
                    val bus = evidenceBus.snapshot()
                    val proofEntries = proofCore.entries()
                    val proof = proofCore.snapshot()
                    val ingressState = ingress.snapshot()
                    val recoveredCount = proof.journalRecoveredEvents.coerceAtMost(proofEntries.size.toLong()).toInt()
                    val recoveredEntries = proofEntries.take(recoveredCount)

                    val eventTypeCounts = linkedMapOf<String, Long>()
                    bus.coverage.forEach { entry ->
                        eventTypeCounts[entry.eventType] = entry.complete + entry.partial + entry.missing + entry.duplicate
                    }
                    recoveredEntries.forEach { entry ->
                        eventTypeCounts[entry.evidence.type] = (eventTypeCounts[entry.evidence.type] ?: 0L) + 1L
                    }
                    val coverageCounts = linkedMapOf(
                        "complete" to bus.coverage.sumOf { it.complete },
                        "partial" to bus.coverage.sumOf { it.partial },
                        "missing" to bus.coverage.sumOf { it.missing },
                        "duplicate" to bus.coverage.sumOf { it.duplicate }
                    )
                    recoveredEntries.forEach { entry ->
                        val key = entry.evidence.coverage.name.lowercase()
                        coverageCounts[key] = (coverageCounts[key] ?: 0L) + 1L
                    }
                    val processResets = root.globalAnalysisResets.toLong() + if (proof.journalRecoveredEvents > 0L) 1L else 0L
                    val rejectedCritical = ingressState.criticalRejected + proof.rejectedEvents
                    val exportGrade = when {
                        root.completeRounds == 0 || rejectedCritical > 0L -> ProofGrade.P0_INCOMPLETE
                        root.captureGaps > 0 || processResets > 0L -> minProof(root.proofGrade, ProofGrade.P1_OBSERVATION)
                        else -> root.proofGrade
                    }
                    val adaptiveExport = ProviderAdaptiveExport.from(root)
                    val limitations = buildSet {
                        if (root.completeRounds == 0) add("no_complete_round_evidence")
                        if (root.partialRounds > 0) add("partial_round_evidence_present")
                        if (root.captureGaps > 0) add("capture_gaps_present")
                        if (root.opaquePayloads > 0) add("opaque_payloads_present")
                        if (root.ring != ShieldRing.PRIME) add("limited_capture_ring_${root.ring.name.lowercase()}")
                        if (ingressState.criticalRejected > 0) add("critical_ingress_rejection")
                        if (proof.rejectedEvents > 0) add("proofcore_rejection")
                        if (proof.journalRecoveredEvents > 0) add("critical_journal_replayed_after_process_restart")
                        if (proof.journalWriteFailures > 0) add("critical_journal_write_failure")
                        if (proof.journalFullRejections > 0) add("critical_journal_capacity_exhausted")
                        if (proof.journalCorruptRecords > 0) add("critical_journal_corrupt_tail_recovered")
                        if (root.pageCoverage != PageCoverage.FULL) add("page_coverage_${root.pageCoverage.name.lowercase()}")
                        addAll(adaptiveExport.signedLimitations())
                    }
                    val baseExplanation = if (exportGrade != root.proofGrade) {
                        "${root.proofExplanation.take(150)}; exported grade capped to ${exportGrade.name} by coverage limitations"
                    } else root.proofExplanation
                    val explanation = "$baseExplanation; ${adaptiveExport.signedExplanationSuffix()}".take(640)
                    val manifest = ProofCoverageManifest(
                        generatedAtMs = System.currentTimeMillis(),
                        totalCanonicalEvents = eventTypeCounts.values.sum(),
                        chainedEvents = proofEntries.size.toLong(),
                        completeRounds = root.completeRounds.toLong(),
                        partialRounds = root.partialRounds.toLong(),
                        captureGaps = root.captureGaps.toLong(),
                        opaquePayloads = root.opaquePayloads.toLong(),
                        decodedPayloads = root.decodedPayloads.toLong(),
                        processResets = processResets,
                        rejectedCriticalEvents = rejectedCritical,
                        eventTypeCounts = eventTypeCounts,
                        coverageCounts = coverageCounts,
                        limitations = limitations,
                        proofGrade = exportGrade,
                        explanation = explanation
                    )
                    val manifestHash = MessageDigest.getInstance("SHA-256")
                        .digest(ProofCoverageManifestCodec.encode(manifest))
                        .joinToString("") { "%02x".format(it) }
                    val checkpoint = proofCore.signCheckpoint(proofSigner, manifestHash, exportGrade)
                            ProofCheckpointExport(proofEntries, checkpoint, manifest)
                        }
                    }
                } finally {
                    endSystemMutation()
                }
            }
            runCatching { callback(result) }.onFailure { logger.recordSystem("Proof checkpoint callback failed: ${it.message}") }
        }
    }


    fun isCaptureUserEnabled(): Boolean = captureUserEnabled.get()

    fun setCaptureUserEnabled(enabled: Boolean) {
        val changed = captureUserEnabled.getAndSet(enabled) != enabled
        if (!changed) return
        val current = stateStore.snapshot()
        val status = if (!enabled) CaptureStatus.DISABLED else when (current.ring) {
            ShieldRing.PRIME -> if (current.pageCoverage.ordinal >= PageCoverage.METADATA_ONLY.ordinal) CaptureStatus.READY else CaptureStatus.INSTALLING
            ShieldRing.ECHO, ShieldRing.BEACON -> CaptureStatus.DEGRADED
        }
        trackedSystemMutation { stateStore.setCapture(status) }
        logger.recordSystem("User capture gate=" + if (enabled) "enabled" else "disabled")
    }

    fun bindPantheonRouter(router: ShieldRouter) {
        trackedSystemMutation {
            pantheon.bindRouter(router) { reason ->
                scope.launch { serializedSystemMutation { resetAnalysisState("Parvati: $reason") } }
            }
        }
    }

    fun recordUiFailure(component: String, error: Throwable) {
        logger.recordSystem("UI $component disabled after ${error.javaClass.simpleName}: ${error.message}")
    }

    private fun enqueue(event: ShieldEvent): Boolean {
        if (!captureUserEnabled.get() && event.type !in CAPTURE_CONTROL_EVENTS) return true
        val sanitized = ShieldEventSanitizer.sanitize(event)
        val accepted = ingress.offer(sanitized)
        val snapshot = ingress.snapshot()
        var rejectionMessage: String? = null
        trackedSystemMutation {
            stateStore.ingress(snapshot)
            if (!accepted) {
                val priority = ShieldEventIngress.priorityOf(sanitized)
                rejectionMessage = when (priority) {
                    ShieldEventIngress.Priority.CRITICAL -> "Critical Shield ingress full; ${sanitized.type} was rejected and counted"
                    ShieldEventIngress.Priority.NORMAL -> "Normal Shield ingress full; ${sanitized.type} was rejected and counted"
                    ShieldEventIngress.Priority.TELEMETRY -> "Shield telemetry shed under pressure; ${sanitized.type} was counted"
                }
                if (priority == ShieldEventIngress.Priority.CRITICAL) {
                    val message = rejectionMessage!!
                    stateStore.captureGap(message)
                }
            }
        }
        rejectionMessage?.let(logger::recordSystem)
        return accepted
    }

    private suspend fun process(event: ShieldEvent) {
        stateStore.touchEpoch()
        applyConfidence(ConfidenceComponent.EPOCH, 1.0f, "evidence epoch")
        val topLevelNavigation = event.type == "navigation" && event.topFrame
        val observation = journey.observeUrl(event.url, topLevelNavigation)
        if (observation.changed) {
            resetForJourney(observation.journeyId)
        } else if (topLevelNavigation) {
            resetForPage(event.url, event.timestampMs)
        }
        val journeyId = observation.journeyId
        if (topLevelNavigation) stateStore.navigation(event.url, event.timestampMs)
        val canonical = evidenceBus.publish(
            ShieldEventEvidenceAdapter.adapt(event, journeyId, stateStore.snapshot().ring)
        ) ?: return
        if (!proofCore.submit(canonical)) {
            stateStore.captureGap("ProofCore queue full; critical evidence was not chained")
            logger.recordSystem("ProofCore critical chain rejection type=${event.type} sequence=${canonical.sequence}")
        }

        var providerSnapshot = providerLearner.snapshot()
        if (event.type == "navigation") {
            handleIntelligenceFindings(fraudIntelligence.observeNavigation(event, journeyId))
            val identity = fraudIntelligence.snapshot()
            stateStore.provider(identity.providerId, identity.providerHost)
            providerSnapshot = providerLearner.observeNavigation(event.url, event.timestampMs)
            providerSnapshot?.let(stateStore::providerLearning)
        }

        val decoded = if (event.body != null || event.captureUnavailable || event.payloadKind.contains("BINARY", true)) {
            payloadDecoder.decode(event).also { payload ->
                stateStore.decoded(payload.level, payload.opaque, event.timestampMs)
                handleIntelligenceFindings(fraudIntelligence.observeDecoded(event, payload, journeyId))
            }
        } else null
        if (event.type != "navigation") {
            val priorStatus = stateStore.snapshot().providerAdapterStatus
            providerSnapshot = providerLearner.observeEvent(event, decoded)
            providerSnapshot?.let(stateStore::providerLearning)
            if (priorStatus != ProviderAdapterStatus.DRIFT_DETECTED.name && providerSnapshot?.status == ProviderAdapterStatus.DRIFT_DETECTED) {
                submitDerivedCriticalEvidence(
                    source = event,
                    journeyId = journeyId,
                    type = "integrity_contradiction",
                    reason = "provider financial schema drift: ${providerSnapshot?.lastRevisionReason.orEmpty().take(160)}"
                )
            }
        }

        var completedFinancialFact: RoundFact? = null
        val financialClassification = financialClassifier.classify(event, decoded)
        stateStore.financialClassification(financialClassification.bucket, event.timestampMs)
        val financialSuspended = providerSnapshot?.status == ProviderAdapterStatus.DRIFT_DETECTED || stateStore.snapshot().providerFinancialAnalysisSuspended
        val assemblyPayload = when {
            financialSuspended && financialClassification.bucket in setOf(FinancialBucket.REAL_ROUND, FinancialBucket.PARTIAL_ROUND) -> {
                stateStore.providerFinancialObservationSuppressed(event.timestampMs, providerSnapshot?.lastRevisionReason.orEmpty().ifBlank { "critical schema drift" })
                null
            }
            financialClassification.bucket in setOf(FinancialBucket.REAL_ROUND, FinancialBucket.PARTIAL_ROUND) -> decoded ?: payloadDecoder.decode(event)
            else -> null
        }
        if (assemblyPayload != null) {
            roundAssembler.observe(event, assemblyPayload, journeyId, fraudIntelligence.snapshot().providerId)?.let { assembly ->
                val fact = assembly.complete
                if (fact != null && financialClassifier.classify(fact).bucket == FinancialBucket.REAL_ROUND) {
                    completedFinancialFact = fact
                    completeRoundCount++
                    totalWager += fact.bet
                    totalReturn += fact.win
                    val observedRtp = if (completeRoundCount > 20 && totalWager > 0.0) totalReturn / totalWager * 100.0 else null
                    stateStore.completeRound(fact.timestampMs, observedRtp, completeRoundCount)
                    pantheon.observeFinancialRound(fact)
                    val arjunaEvent = event.copy(
                        type = "round_fact",
                        roundId = fact.roundId,
                        bet = fact.bet,
                        win = fact.win,
                        valid = true,
                        timestampMs = fact.timestampMs
                    )
                    val arjunaAnalysis = arjuna.onSpin(arjunaEvent)
                    applyConfidence(ConfidenceComponent.ARJUNA, arjunaAnalysis?.confidenceQuality() ?: 0.45f, "Classifier-approved complete round analysis")
                    handleIntelligenceFindings(fraudIntelligence.observeRound(fact))
                    providerLearner.recordRound(fact)?.let(stateStore::providerLearning)
                } else if (assembly.partial || fact != null) {
                    val missing = if (fact == null) assembly.missingFields else financialClassifier.classify(fact).missingFields
                    stateStore.partialRound(event.timestampMs, missing)
                }
            }
        }

        handleFusionFindings(evasionFusion.observe(event, canonical))
        pantheon.observe(event, journeyId, stateStore.snapshot().ring)
        val protectionAction = completedFinancialFact?.let { fact ->
            userProtection.recordRound(fact.bet, fact.win, fact.timestampMs)
        } ?: userProtection.evaluateTime(event.timestampMs)
        dispatchProtection(protectionAction)

        when (event.type) {
            "navigation" -> {
                shiva.personaFor(journeyId)
                applyConfidence(ConfidenceComponent.SHIVA, 0.95f, "persona stable")
            }
            "probe_ready" -> {
                shiva.personaFor(journeyId)
                stateStore.evidence()
                applyConfidence(ConfidenceComponent.SHIVA, 1.0f, "Prime probe ready")
            }
            "persona_request" -> applyConfidence(ConfidenceComponent.SHIVA, 0.95f, "persona requested")
            "fingerprint_read" -> {
                shiva.onFingerprintRead(event.api, event.timestampMs)
                applyConfidence(ConfidenceComponent.SHIVA, 1.0f, "fingerprint read observed")
            }
            "web_request_start" -> { ganesha.onRequest(event); stateStore.evidence() }
            "web_request_complete", "web_request_error" -> analyzeTiming(event)
            "http_response" -> analyzePrimeResponse(event, journeyId)
            "http_request" -> stateStore.evidence()
            "spin_observation", "spin_invalid" -> {
                stateStore.evidence(meaningful = completedFinancialFact != null, timestampMs = event.timestampMs)
                if (completedFinancialFact == null) {
                    applyConfidence(ConfidenceComponent.ARJUNA, 0.35f, "Round observation awaiting complete financial evidence")
                }
            }
            "probe_error" -> {
                stateStore.captureGap(event.reason.ifBlank { "Prime page probe unavailable" })
                applyConfidence(ConfidenceComponent.SHIVA, 0.25f, "Prime probe error")
            }
            "capture_loss", "capture_gap" -> {
                stateStore.captureGap(event.reason.ifBlank { "Capture producer reported evidence loss" })
                applyConfidence(ConfidenceComponent.EPOCH, 0.20f, "Capture loss reported")
            }
            "engine_failure" -> {
                stateStore.captureGap(event.reason.ifBlank { "Browser engine failure" })
                applyConfidence(ConfidenceComponent.SHIVA, 0.15f, "Engine failure evidence")
            }
            "spin_partial" -> {
                stateStore.partialRound(event.timestampMs, setOf("round_completion"))
            }
            "websocket_frame" -> {
                stateStore.websocketFrame(event)
                stateStore.evidence(timestampMs = event.timestampMs, meaningful = event.body != null)
            }
            "echo_ready" -> {
                stateStore.captureBridgeReady(ShieldRing.ECHO)
                stateStore.evidence()
                applyConfidence(ConfidenceComponent.ECHO, 0.55f, "Echo bridge ready; transport and frame coverage remain limited")
            }
            "echo_fingerprint" -> analyzeEchoFingerprint(journeyId, event.api)
            "echo_request_structure" -> analyzeEchoRequest(event)
            "echo_latency" -> analyzeEchoLatency(event)
            "echo_response" -> analyzeEchoResponse(event)
            "echo_outcome" -> analyzeEchoOutcome(event)
            "echo_redirect_burst" -> {
                stateStore.echoRedirectBurst("Redirect burst detected: ${event.reason}")
                applyConfidence(ConfidenceComponent.ECHO, 0.35f, "redirect burst")
            }
            "echo_failure" -> {
                stateStore.alert("Echo observation warning: ${event.reason}")
                applyConfidence(ConfidenceComponent.ECHO, 0.45f, "Echo failure")
            }
        }
    }

    private suspend fun analyzeTiming(event: ShieldEvent) {
        val finding = ganesha.onResponse(event)
        val quality = when (finding) {
            null -> 0.40f
            is GaneshaFinding.Observing -> 0.70f
            is GaneshaFinding.Normal -> 1.0f
            is GaneshaFinding.Anomaly -> 0.0f
        }
        if (finding is GaneshaFinding.Anomaly) logger.recordFinding(ModuleId.GANESHA, "${finding.durationMs}ms median=${finding.medianMs} MAD=${finding.madMs}")
        applyConfidence(ConfidenceComponent.GANESHA, quality, "timing observation")
        stateStore.evidence()
    }

    private suspend fun analyzePrimeResponse(event: ShieldEvent, journeyId: String) {
        if (KrishnaController.classifyResource(event.url) in CONFIG_ROLES) {
            val schemaHash = withContext(ShieldDispatchers.io) { KrishnaSchemaHasher.hashBoundedClone(event.body) }
            if ((event.captureLimited || event.captureUnavailable) && schemaHash == null) stateStore.captureGap("Configuration capture incomplete for ${event.url.take(120)}")
            val finding = krishna.onResponse(journeyId, PreparedConfigObservation(event, schemaHash))
            val quality = when (finding) {
                null, KrishnaFinding.Ignored -> 0.40f
                KrishnaFinding.BaselineStored, KrishnaFinding.Stable -> 1.0f
                KrishnaFinding.Deferred -> 0.80f
                is KrishnaFinding.PayloadChanged -> 0.35f
                is KrishnaFinding.SchemaDriftDetected -> 0.0f
            }
            applyConfidence(ConfidenceComponent.KRISHNA, quality, "Prime schema hash")
        }
        stateStore.evidence()
    }

    private suspend fun analyzeEchoFingerprint(journeyId: String, fingerprint: String) {
        val persona = shiva.personaFor(journeyId)
        val value = "$journeyId|${persona?.canvasNoiseSeed}|${fingerprint.take(1024)}"
        withContext(ShieldDispatchers.io) { MessageDigest.getInstance("SHA-256").digest(value.toByteArray()) }
        stateStore.echoFingerprint()
        stateStore.setModule(ModuleId.SHIVA, ModuleHealth.LEARNING)
        applyConfidence(ConfidenceComponent.SHIVA, 0.65f, "Echo fingerprint metadata observation; full fingerprint coverage is unavailable")
    }

    private suspend fun analyzeEchoRequest(event: ShieldEvent) {
        withContext(ShieldDispatchers.io) {
            MessageDigest.getInstance("SHA-256").digest((event.url + "|" + event.api).take(4096).toByteArray())
        }
        stateStore.echoRequestStructure()
        applyConfidence(ConfidenceComponent.KRISHNA, 0.85f, "Echo request structure")
    }

    private suspend fun analyzeEchoLatency(event: ShieldEvent) {
        val finding = ganesha.analyzer(RequestCategory.SPIN).observe(event.durationMs.coerceAtLeast(0L))
        if (finding is GaneshaFinding.Anomaly) {
            stateStore.latencyAnomaly("Echo resource latency anomaly: ${finding.durationMs}ms", finding.consecutive >= 2)
            applyConfidence(ConfidenceComponent.GANESHA, 0.0f, "Echo latency anomaly")
        } else applyConfidence(ConfidenceComponent.GANESHA, 0.85f, "Echo resource latency")
        stateStore.evidence()
    }

    private suspend fun analyzeEchoResponse(event: ShieldEvent) {
        val result = withContext(ShieldDispatchers.io) { echoSchemas.observe(event.url, event.body, event.api) }
        stateStore.echoRequestStructure()
        when {
            result == null -> applyConfidence(ConfidenceComponent.KRISHNA, 0.45f, "Echo schema unavailable")
            result.baseline || result.matched -> applyConfidence(ConfidenceComponent.KRISHNA, 0.95f, "Echo schema stable")
            else -> {
                stateStore.configDrift("Echo response schema changed: ${KrishnaController.normalizePath(event.url)}", semantic = true)
                logger.recordFinding(ModuleId.KRISHNA, "Echo schema mismatch ${result.hash.take(12)}")
                applyConfidence(ConfidenceComponent.KRISHNA, 0.0f, "Echo schema mismatch")
            }
        }
        if (event.durationMs >= 0) analyzeEchoLatency(event)
    }

    private suspend fun analyzeEchoOutcome(event: ShieldEvent) {
        val observedWin = when (event.outcomeClass.uppercase()) {
            "WIN" -> true
            "LOSS" -> false
            else -> null
        }
        if (observedWin == null) {
            stateStore.evidence(timestampMs = event.timestampMs)
            applyConfidence(ConfidenceComponent.ECHO, 0.45f, "Unclassified DOM outcome observation")
            return
        }
        val result = echoOutcomes.observe(observedWin)
        val message = if (result.burst) {
            "DOM-only outcome pattern observed. This is not a monetary RTP finding and requires complete round evidence."
        } else null
        stateStore.echoOutcome(result.currentLossStreak, ModuleHealth.LEARNING, message)
        if (result.burst) logger.recordFinding(ModuleId.ARJUNA, "Echo DOM outcome burst; non-financial observation")
        applyConfidence(ConfidenceComponent.ECHO, if (result.burst) 0.35f else 0.55f, "Echo DOM outcome observation")
        stateStore.evidence(timestampMs = event.timestampMs)
    }

    private fun handleIntelligenceFindings(findings: List<com.gaurishankar.pantheon.proofshield.IntelligenceFinding>) {
        findings.forEach { finding ->
            stateStore.intelligenceFinding(finding)
            logger.recordSystem("Fraud intelligence ${finding.code}: ${finding.explanation.take(180)}")
        }
    }

    private suspend fun handleFusionFindings(findings: List<FusionFinding>) {
        findings.forEach { finding ->
            val prefix = when (finding.severity) {
                FusionSeverity.OBSERVATION -> "ProofShield observation"
                FusionSeverity.WARNING -> "ProofShield review warning"
                FusionSeverity.CRITICAL -> "ProofShield integrity warning"
            }
            stateStore.alert("$prefix: ${finding.explanation}")
            val module = when (finding.shield) {
                ShieldId.GANESHA, ShieldId.CHANDRA -> ModuleId.GANESHA
                ShieldId.KRISHNA, ShieldId.SURYA -> ModuleId.KRISHNA
                else -> ModuleId.ARJUNA
            }
            logger.recordFinding(module, "${finding.code}: ${finding.corroboration.sorted().joinToString(",")}")
            val component = when (module) {
                ModuleId.GANESHA -> ConfidenceComponent.GANESHA
                ModuleId.KRISHNA -> ConfidenceComponent.KRISHNA
                ModuleId.ARJUNA -> ConfidenceComponent.ARJUNA
                ModuleId.SHIVA -> ConfidenceComponent.SHIVA
            }
            val quality = when (finding.severity) {
                FusionSeverity.OBSERVATION -> 0.65f
                FusionSeverity.WARNING -> 0.30f
                FusionSeverity.CRITICAL -> 0.0f
            }
            applyConfidence(component, quality, finding.code)
        }
    }

    private fun dispatchProtection(action: ProtectionAction?) {
        if (action == null) return
        stateStore.alert("${action.title}: ${action.nextAction}")
        logger.recordSystem("User protection ${action.code}: ${action.explanation.take(180)}")
        runCatching { protectionListener?.invoke(action) }
            .onFailure { logger.recordSystem("Protection listener failed: ${it.message}") }
    }

    private suspend fun applyConfidence(component: ConfidenceComponent, quality: Float, reason: String) {
        val update = ShieldConfidence.consume(component, quality)
        stateStore.confidence(update.score)
        if (update.tripGlobalBreaker && !globalCircuitBreaker.isTripped() && globalCircuitBreaker.recordFailure()) {
            resetAnalysisState(reason)
            return
        }
        if (globalCircuitBreaker.isTripped() && ShieldConfidence.canRearm()) {
            globalCircuitBreaker.reset()
            ShieldConfidence.rearm()
            stateStore.setGlobalBreaker(false)
            logger.recordSystem("Global analysis CircuitBreaker re-armed.")
        }
    }

    private fun submitDerivedCriticalEvidence(source: ShieldEvent, journeyId: String, type: String, reason: String) {
        val derived = source.copy(
            type = type,
            sourceEventId = source.sourceEventId.ifBlank { "${source.type}|${source.timestampMs}" } + "|$type",
            category = "INTEGRITY",
            body = null,
            bet = null,
            win = null,
            valid = true,
            reason = reason.take(240),
            payloadKind = "METADATA_ONLY"
        )
        val canonical = evidenceBus.publish(
            ShieldEventEvidenceAdapter.adapt(derived, journeyId, stateStore.snapshot().ring)
        ) ?: return
        if (!proofCore.submit(canonical)) {
            stateStore.captureGap("ProofCore rejected derived critical evidence: ${type.take(80)}")
            logger.recordSystem("ProofCore derived critical rejection type=$type sequence=${canonical.sequence}")
        }
    }

    private suspend fun resetAnalysisState(reason: String) {
        if (!resetInProgress.compareAndSet(false, true)) return
        try {
            ganesha.resetForJourney(); krishna.resetForJourney(); arjuna.resetForJourney(); shiva.resetAnalysisKeepPersona()
            echoSchemas.reset(); echoOutcomes.reset(); evasionFusion.reset(); roundAssembler.reset(); fraudIntelligence.reset()
            completeRoundCount = 0; totalWager = 0.0; totalReturn = 0.0
            val epoch = withContext(ShieldDispatchers.io) { epochs.forceRotate() }
            ShieldConfidence.acknowledgeGlobalReset()
            stateStore.globalAnalysisReset(reason, ShieldConfidence.currentScore())
            pantheon.acknowledgeAnalysisReset(reason)
            logger.recordSystem("Analysis reset at Epoch:${epoch.id}; browser and network remained untouched.")
        } finally { resetInProgress.set(false) }
    }


    private fun resetForPage(url: String, timestampMs: Long) {
        roundAssembler.reset()
        arjuna.resetForJourney()
        completeRoundCount = 0
        totalWager = 0.0
        totalReturn = 0.0
        pantheon.resetForPage()
        providerLearner.resetPage()
        logger.recordSystem("Top-level page changed; page-scoped analysis reset for ${url.take(180)} at $timestampMs")
    }

    private fun resetForJourney(journeyId: String) {
        ganesha.resetForJourney(); krishna.resetForJourney(); arjuna.resetForJourney(); shiva.resetForJourney(journeyId)
        echoSchemas.reset(); echoOutcomes.reset(); evasionFusion.reset(); roundAssembler.reset(); fraudIntelligence.reset()
        completeRoundCount = 0; totalWager = 0.0; totalReturn = 0.0
        ShieldConfidence.resetForJourney(); globalCircuitBreaker.reset()
        pantheon.resetForJourney(journeyId)
        providerLearner.resetJourney()
        stateStore.resetForJourney(stateStore.snapshot().captureStatus)
        logger.recordSystem("Journey changed; bounded Pantheon analysis state reset.")
    }

    private fun parseBounded(json: JSONObject): ShieldEvent? {
        val type = json.optString("type").take(64)
        if (type.isBlank()) return null
        val category = json.optString("category").take(32)
        val recognized = category in setOf("SPIN", "CONFIG", "ROUND", "SETTLEMENT", "PAYTABLE")
        val bodyLimit = if (recognized) 16 * 1024 else 4 * 1024
        return ShieldEvent(
            type = type,
            sourceEventId = json.optString("sourceEventId", json.optString("bridgeEventId")).take(192),
            url = json.optString("url", json.optString("pageUrl", json.optString("frameUrl"))).take(4096),
            requestId = json.optString("requestId").take(128),
            sessionId = json.optString("sessionId").take(160),
            journeyId = json.optString("journeyId").take(160),
            frameId = json.optString("frameId").take(160),
            documentId = json.optString("documentId").take(160),
            roundId = json.optString("roundId").take(160),
            rulesVersion = json.optString("rulesVersion").take(160),
            category = category,
            durationMs = json.optLong("durationMs", -1L).coerceIn(-1L, 300_000L),
            timestampMs = json.optLong("timestampMs", System.currentTimeMillis()).coerceAtLeast(0L),
            body = if (json.has("body") && !json.isNull("body")) json.optString("body").take(bodyLimit) else null,
            captureLimited = json.optBoolean("captureLimited", false),
            captureUnavailable = json.optBoolean("captureUnavailable", false),
            api = json.optString("api").take(96),
            bet = json.optNullableDouble("betAmount"),
            win = json.optNullableDouble("winAmount"),
            outcomeClass = json.optString("outcomeClass", "UNKNOWN").uppercase().take(16),
            extractionConfidence = json.optDouble("extractionConfidence", 1.0).takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 1.0,
            valid = json.optBoolean("valid", type != "spin_invalid"),
            reason = when (type) {
                "capture_loss" -> "network=${json.optInt("droppedNetwork", 0)} metadata=${json.optInt("droppedMetadata", 0)}"
                else -> json.optString("reason", json.optString("message")).take(240)
            },
            topFrame = json.optBoolean("topFrame", true),
            payloadKind = json.optString("payloadKind").take(32),
            websocketDirection = json.optString("websocketDirection").take(32),
            websocketOpcode = json.optInt("websocketOpcode", -1).coerceIn(-1, 15),
            websocketPayloadLength = json.optInt("websocketPayloadLength", 0).coerceAtLeast(0),
            websocketPayloadHash = json.optString("websocketPayloadHash").take(128),
            websocketHashedBytes = json.optInt("websocketHashedBytes", 0).coerceAtLeast(0),
            websocketHashComplete = json.optBoolean("websocketHashComplete", false),
            sensitiveRedacted = json.optBoolean("sensitiveRedacted", false)
        )
    }

    private fun beginSystemMutation() {
        if (activeMutations.incrementAndGet() == 1) systemRevision.incrementAndGet()
    }

    private fun endSystemMutation() {
        val remaining = activeMutations.decrementAndGet()
        check(remaining >= 0) { "Shield system mutation counter underflow" }
        if (remaining == 0) systemRevision.incrementAndGet()
    }


    private suspend fun <T> serializedSystemMutation(block: suspend () -> T): T =
        systemMutationMutex.withLock {
            beginSystemMutation()
            try { block() } finally { endSystemMutation() }
        }

    private inline fun <T> trackedSystemMutation(block: () -> T): T {
        beginSystemMutation()
        return try { block() } finally { endSystemMutation() }
    }

    private fun minProof(a: ProofGrade, b: ProofGrade): ProofGrade = if (a.ordinal <= b.ordinal) a else b

    private companion object {
        val CAPTURE_CONTROL_EVENTS = setOf("navigation", "engine_failure", "probe_ready", "echo_ready", "probe_error", "echo_failure")
    }

    private fun JSONObject.optNullableDouble(name: String): Double? {
        if (!has(name) || isNull(name)) return null
        return optDouble(name, Double.NaN).takeIf(Double::isFinite)
    }

    private companion object {
        val CONFIG_ROLES = setOf(ResourceRole.BOOTSTRAP, ResourceRole.GAME_CONFIG, ResourceRole.PAYTABLE, ResourceRole.PROVIDER_MANIFEST)
    }
}

object ShieldRuntimeHolder {
    private val lock = Any()
    @Volatile private var coordinator: ShieldCoordinator? = null
    private var starting = false
    private val callbacks = mutableListOf<(Result<ShieldCoordinator>) -> Unit>()

    fun startAsync(context: Context, callback: (Result<ShieldCoordinator>) -> Unit) {
        coordinator?.let { callback(Result.success(it)); return }
        var shouldStart = false
        synchronized(lock) {
            coordinator?.let { callback(Result.success(it)); return }
            callbacks += callback
            if (!starting) { starting = true; shouldStart = true }
        }
        if (!shouldStart) return
        val appContext = context.applicationContext
        ShieldDispatchers.analysisScope.launch {
            val result = runCatching { ShieldCoordinator(appContext) }
            val pending = synchronized(lock) {
                result.onSuccess { coordinator = it }
                starting = false
                callbacks.toList().also { callbacks.clear() }
            }
            pending.forEach { cb -> runCatching { cb(result) } }
        }
    }

    fun peek(): ShieldCoordinator? = coordinator
}
