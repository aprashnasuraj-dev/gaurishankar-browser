package com.gaurishankar.pantheon

import com.gaurishankar.pantheon.proofshield.DecoderLevel
import com.gaurishankar.pantheon.proofshield.FinancialBucket
import com.gaurishankar.pantheon.proofshield.IntelligenceFinding
import com.gaurishankar.pantheon.proofshield.IntelligenceSeverity
import com.gaurishankar.pantheon.proofshield.ProofGrade
import com.gaurishankar.pantheon.proofshield.adaptive.ProviderLearningSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Single source of truth for engine, capture, analysis, and proof readiness. */
class ShieldStateStore(private val epochs: EvidenceEpochManager = EvidenceEpochManager()) {
    private val mutable = MutableStateFlow(tag(ShieldState()))
    val state: StateFlow<ShieldState> = mutable.asStateFlow()

    fun snapshot(): ShieldState = mutable.value

    fun resetForJourney(captureStatus: CaptureStatus) = update { previous ->
        ShieldState(
            captureStatus = captureStatus,
            ring = previous.ring,
            engineMessage = previous.engineMessage,
            engineHealth = previous.engineHealth,
            engineStage = previous.engineStage,
            engineFailure = previous.engineFailure,
            activeUrl = previous.activeUrl,
            pageCoverage = if (previous.activeUrl.isBlank() || previous.activeUrl == "about:blank") PageCoverage.NO_PAGE else PageCoverage.ENGINE_ONLY,
            confidenceScore = ShieldConfidence.currentScore(),
            beaconSamples = previous.beaconSamples,
            beaconNetworkDeltaBytes = previous.beaconNetworkDeltaBytes,
            beaconBatteryPercent = previous.beaconBatteryPercent,
            beaconTouchRegularity = previous.beaconTouchRegularity,
            ingressTelemetryShed = previous.ingressTelemetryShed,
            ingressNormalRejected = previous.ingressNormalRejected,
            ingressCriticalRejected = previous.ingressCriticalRejected
        )
    }

    fun touchEpoch() = update { it }

    fun setCapture(status: CaptureStatus) = update {
        it.copy(
            captureStatus = status,
            pageCoverage = when {
                status == CaptureStatus.DISABLED -> if (it.activeUrl.isBlank() || it.activeUrl == "about:blank") PageCoverage.NO_PAGE else PageCoverage.ENGINE_ONLY
                status == CaptureStatus.READY && it.pageCoverage == PageCoverage.ENGINE_ONLY -> PageCoverage.METADATA_ONLY
                status == CaptureStatus.DEGRADED && it.pageCoverage == PageCoverage.FULL -> PageCoverage.PARTIAL
                else -> it.pageCoverage
            }
        )
    }

    fun setRing(ring: ShieldRing, message: String) = update { current ->
        val capture = if (current.captureStatus == CaptureStatus.DISABLED) {
            CaptureStatus.DISABLED
        } else when (ring) {
            ShieldRing.PRIME -> CaptureStatus.INSTALLING
            ShieldRing.ECHO, ShieldRing.BEACON -> CaptureStatus.DEGRADED
        }
        current.copy(
            ring = ring,
            engineMessage = message.take(180),
            engineHealth = if (ring == ShieldRing.BEACON) EngineHealth.DEGRADED else EngineHealth.READY,
            engineStage = when (ring) {
                ShieldRing.PRIME -> "prime_engine_ready"
                ShieldRing.ECHO -> "echo_engine_ready"
                ShieldRing.BEACON -> "beacon_ready"
            },
            captureStatus = capture,
            pageCoverage = if (current.activeUrl.isBlank() || current.activeUrl == "about:blank") PageCoverage.NO_PAGE else PageCoverage.ENGINE_ONLY,
            shiva = keepCriticalElseLearning(current.shiva),
            ganesha = keepCriticalElseLearning(current.ganesha),
            krishna = keepCriticalElseLearning(current.krishna),
            arjuna = keepCriticalElseLearning(current.arjuna)
        )
    }

    fun engineStage(stage: String, message: String = "") = update {
        it.copy(engineStage = stage.take(120), engineMessage = message.take(180).ifBlank { it.engineMessage }, engineHealth = EngineHealth.STARTING)
    }

    fun engineFailure(stage: String, message: String) = update {
        it.copy(
            engineStage = stage.take(120),
            engineFailure = message.take(600),
            engineHealth = if (it.ring == ShieldRing.BEACON) EngineHealth.FAILED else EngineHealth.DEGRADED,
            captureStatus = CaptureStatus.DEGRADED,
            pageCoverage = if (it.pageCoverage == PageCoverage.FULL) PageCoverage.PARTIAL else it.pageCoverage,
            alerts = pushAlert(it.alerts, "Engine failure at ${stage.take(80)}: ${message.take(150)}")
        )
    }

    fun captureBridgeReady(ring: ShieldRing) = update { current ->
        current.copy(
            // Prime can provide full transport capture. Echo remains explicitly limited even when
            // its JavaScript bridge is alive because bootstrap traffic, binary frames and
            // cross-origin frames may be unavailable.
            captureStatus = if (current.captureStatus == CaptureStatus.DISABLED) CaptureStatus.DISABLED
                else if (ring == ShieldRing.PRIME) CaptureStatus.READY else CaptureStatus.DEGRADED,
            pageCoverage = if (current.activeUrl.isBlank() || current.activeUrl == "about:blank") PageCoverage.NO_PAGE else PageCoverage.METADATA_ONLY,
            engineHealth = EngineHealth.READY,
            engineStage = if (ring == ShieldRing.PRIME) "prime_capture_ready" else "echo_capture_limited",
            shiva = keepCriticalElseLearning(current.shiva),
            ganesha = keepCriticalElseLearning(current.ganesha),
            krishna = keepCriticalElseLearning(current.krishna),
            arjuna = keepCriticalElseLearning(current.arjuna)
        )
    }

    fun navigation(url: String, timestampMs: Long) = update { previous ->
        previous.copy(
            activeUrl = url.take(4096),
            pageCoverage = if (url.isBlank() || url == "about:blank") PageCoverage.NO_PAGE else PageCoverage.ENGINE_ONLY,
            shiva = keepCriticalElseLearning(previous.shiva),
            ganesha = keepCriticalElseLearning(previous.ganesha),
            krishna = keepCriticalElseLearning(previous.krishna),
            arjuna = keepCriticalElseLearning(previous.arjuna),
            observedRtp = null,
            validSpins = 0,
            invalidSpins = 0,
            zeroWinRatePercent = null,
            currentLossStreak = 0,
            latencyAnomalies = 0,
            configDrifts = 0,
            volatileConfigChanges = 0,
            captureGaps = 0,
            evidenceEvents = 0,
            lastEvidenceAtMs = timestampMs.coerceAtLeast(0L),
            lastMeaningfulEventAtMs = 0L,
            decodedPayloads = 0,
            opaquePayloads = 0,
            decoderLevel = DecoderLevel.D0_METADATA,
            completeRounds = 0,
            partialRounds = 0,
            balanceUpdates = 0,
            configurationObservations = 0,
            outcomeOnlyObservations = 0,
            websocketFrames = 0L,
            sensitiveWebsocketFrames = 0L,
            lastWebsocketFrameAtMs = 0L,
            lastWebsocketFrameBytes = 0,
            lastWebsocketFrameHash = "",
            lastWebsocketHashComplete = false,
            lastWebsocketDirection = "",
            lastWebsocketPayloadKind = "",
            proofGrade = ProofGrade.P0_INCOMPLETE,
            proofExplanation = "No complete round evidence collected for the active page",
            alerts = emptyList()
        )
    }

    fun setAllModules(health: ModuleHealth) = update {
        // Retained for compatibility. ACTIVE is never promoted globally from engine readiness.
        if (health == ModuleHealth.ACTIVE) it else it.copy(shiva = health, ganesha = health, krishna = health, arjuna = health)
    }

    fun setModule(module: ModuleId, health: ModuleHealth) = update { current ->
        when (module) {
            ModuleId.SHIVA -> current.copy(shiva = health)
            ModuleId.GANESHA -> current.copy(ganesha = health)
            ModuleId.KRISHNA -> current.copy(krishna = health)
            ModuleId.ARJUNA -> current.copy(arjuna = health)
        }
    }

    fun evidence(delta: Int = 1, timestampMs: Long = System.currentTimeMillis(), meaningful: Boolean = false) = update {
        it.copy(
            evidenceEvents = (it.evidenceEvents + delta).coerceAtMost(Int.MAX_VALUE),
            lastEvidenceAtMs = maxOf(it.lastEvidenceAtMs, timestampMs),
            lastMeaningfulEventAtMs = if (meaningful) maxOf(it.lastMeaningfulEventAtMs, timestampMs) else it.lastMeaningfulEventAtMs,
            pageCoverage = when {
                meaningful && it.pageCoverage.ordinal < PageCoverage.PARTIAL.ordinal -> PageCoverage.PARTIAL
                it.pageCoverage == PageCoverage.ENGINE_ONLY -> PageCoverage.METADATA_ONLY
                else -> it.pageCoverage
            }
        )
    }

    fun decoded(level: DecoderLevel, opaque: Boolean, timestampMs: Long) = update {
        it.copy(
            decodedPayloads = it.decodedPayloads + if (opaque) 0 else 1,
            opaquePayloads = it.opaquePayloads + if (opaque) 1 else 0,
            decoderLevel = if (level.ordinal > it.decoderLevel.ordinal) level else it.decoderLevel,
            lastEvidenceAtMs = maxOf(it.lastEvidenceAtMs, timestampMs),
            pageCoverage = when {
                opaque && it.pageCoverage.ordinal < PageCoverage.METADATA_ONLY.ordinal -> PageCoverage.METADATA_ONLY
                !opaque && it.pageCoverage.ordinal < PageCoverage.PARTIAL.ordinal -> PageCoverage.PARTIAL
                else -> it.pageCoverage
            }
        )
    }


    fun financialClassification(bucket: FinancialBucket, timestampMs: Long) = update { current ->
        val observedAt = maxOf(current.lastMeaningfulEventAtMs, timestampMs)
        when (bucket) {
            FinancialBucket.BALANCE_ONLY -> current.copy(
                balanceUpdates = current.balanceUpdates + 1,
                lastMeaningfulEventAtMs = observedAt
            )
            FinancialBucket.CONFIGURATION -> current.copy(
                configurationObservations = current.configurationObservations + 1,
                lastMeaningfulEventAtMs = observedAt
            )
            FinancialBucket.OUTCOME_ONLY -> current.copy(
                outcomeOnlyObservations = current.outcomeOnlyObservations + 1,
                lastMeaningfulEventAtMs = observedAt
            )
            else -> current
        }
    }

    fun websocketFrame(event: ShieldEvent) = update { current ->
        current.copy(
            websocketFrames = (current.websocketFrames + 1L).coerceAtMost(Long.MAX_VALUE),
            sensitiveWebsocketFrames = (current.sensitiveWebsocketFrames + if (event.sensitiveRedacted) 1L else 0L).coerceAtMost(Long.MAX_VALUE),
            lastWebsocketFrameAtMs = maxOf(current.lastWebsocketFrameAtMs, event.timestampMs),
            lastWebsocketFrameBytes = event.websocketPayloadLength.coerceAtLeast(0),
            lastWebsocketFrameHash = event.websocketPayloadHash.take(64),
            lastWebsocketHashComplete = event.websocketHashComplete,
            lastWebsocketDirection = event.websocketDirection.take(32),
            lastWebsocketPayloadKind = event.payloadKind.take(48)
        )
    }

    fun partialRound(timestampMs: Long, missing: Set<String>) = update {
        it.copy(
            partialRounds = it.partialRounds + 1,
            lastMeaningfulEventAtMs = maxOf(it.lastMeaningfulEventAtMs, timestampMs),
            pageCoverage = PageCoverage.PARTIAL,
            proofGrade = ProofGrade.P0_INCOMPLETE,
            proofExplanation = "Partial round evidence; missing ${missing.sorted().joinToString(", ").take(160)}"
        )
    }

    fun completeRound(timestampMs: Long, observedRtp: Double?, validRounds: Int) = update {
        it.copy(
            completeRounds = it.completeRounds + 1,
            validSpins = validRounds,
            observedRtp = observedRtp,
            lastMeaningfulEventAtMs = maxOf(it.lastMeaningfulEventAtMs, timestampMs),
            pageCoverage = PageCoverage.FULL,
            proofGrade = maxProof(it.proofGrade, ProofGrade.P1_OBSERVATION),
            proofExplanation = "Complete round evidence captured and chained",
            arjuna = if (it.arjuna == ModuleHealth.CRITICAL) it.arjuna else ModuleHealth.ACTIVE,
            shiva = if (it.shiva == ModuleHealth.CRITICAL) it.shiva else ModuleHealth.ACTIVE
        )
    }

    fun proofStatus(grade: ProofGrade, explanation: String) = update {
        it.copy(proofGrade = maxProof(it.proofGrade, grade), proofExplanation = explanation.take(240))
    }

    fun provider(providerId: String, host: String) = update {
        it.copy(providerIdentity = providerId.take(120).ifBlank { "unknown" }, providerHost = host.take(160))
    }

    fun providerLearning(snapshot: ProviderLearningSnapshot) = update { current ->
        val statusChanged = current.providerAdapterStatus != snapshot.status.name
        val persistenceChanged = current.providerPersistenceHealthy != snapshot.persistenceHealthy
        val alert = when {
            statusChanged && snapshot.status.name == "DRIFT_DETECTED" -> "Provider adapter detected critical financial schema drift; affected analysis is suspended pending relearning."
            statusChanged && snapshot.status.name == "DEGRADED" -> "Provider adapter confidence degraded after contradictory observations."
            persistenceChanged && !snapshot.persistenceHealthy -> "Provider adapter persistence degraded: ${snapshot.persistenceMessage.take(120)}"
            else -> null
        }
        current.copy(
            providerAdapterId = snapshot.adapterId.take(64),
            providerAdapterStatus = snapshot.status.name,
            providerAdapterConfidence = snapshot.confidence.toFloat().coerceIn(0f, 1f),
            providerValidationGatesPassed = snapshot.validationGatesPassed,
            providerEndpointPatterns = snapshot.endpointPatterns.coerceAtLeast(0),
            providerObservedFormats = snapshot.formats.map { format -> format.name }.sorted().joinToString(",").take(240),
            providerAdapterVersion = snapshot.version.coerceAtLeast(0L),
            providerReconciledRounds = snapshot.reconciledRounds.coerceAtLeast(0L),
            providerPersistenceHealthy = snapshot.persistenceHealthy,
            providerPersistenceMessage = snapshot.persistenceMessage.take(160),
            providerPersistedAdapters = snapshot.persistedAdapters.coerceAtLeast(0),
            providerMappedFields = snapshot.mappedFields.coerceAtLeast(0),
            providerSchemaPaths = snapshot.schemaPaths.coerceAtLeast(0),
            providerLastRevisionReason = snapshot.lastRevisionReason.take(120),
            providerFinancialAnalysisSuspended = snapshot.status.name == "DRIFT_DETECTED",
            alerts = alert?.let { pushAlert(current.alerts, it) } ?: current.alerts
        )
    }


    fun providerFinancialObservationSuppressed(timestampMs: Long, reason: String) = update { current ->
        current.copy(
            providerSuppressedFinancialEvents = current.providerSuppressedFinancialEvents + 1L,
            lastEvidenceAtMs = maxOf(current.lastEvidenceAtMs, timestampMs),
            alerts = if (current.providerSuppressedFinancialEvents == 0L) {
                pushAlert(current.alerts, "Financial interpretation suspended: ${reason.take(120)}")
            } else current.alerts
        )
    }

    fun ingress(snapshot: ShieldEventIngress.Snapshot) = update {
        it.copy(
            ingressTelemetryShed = snapshot.telemetryShed,
            ingressNormalRejected = snapshot.normalRejected,
            ingressCriticalRejected = snapshot.criticalRejected
        )
    }

    fun intelligenceFinding(finding: IntelligenceFinding) = update { current ->
        val targetModule = when {
            finding.code.contains("settlement") || finding.code.contains("payout") -> ModuleId.ARJUNA
            finding.code.contains("configuration") || finding.code.contains("randomness") -> ModuleId.KRISHNA
            else -> ModuleId.SHIVA
        }
        val health = when (finding.severity) {
            IntelligenceSeverity.INFORMATION -> ModuleHealth.ACTIVE
            IntelligenceSeverity.OBSERVATION -> ModuleHealth.LEARNING
            IntelligenceSeverity.WARNING -> ModuleHealth.WARNING
            IntelligenceSeverity.CRITICAL -> ModuleHealth.CRITICAL
        }
        val updated = when (targetModule) {
            ModuleId.SHIVA -> current.copy(shiva = maxHealth(current.shiva, health))
            ModuleId.GANESHA -> current.copy(ganesha = maxHealth(current.ganesha, health))
            ModuleId.KRISHNA -> current.copy(krishna = maxHealth(current.krishna, health))
            ModuleId.ARJUNA -> current.copy(arjuna = maxHealth(current.arjuna, health))
        }
        updated.copy(
            proofGrade = maxProof(updated.proofGrade, finding.proofGrade),
            proofExplanation = finding.explanation.take(240),
            alerts = pushAlert(updated.alerts, "${finding.title}: ${finding.explanation}")
        )
    }

    fun confidence(score: Float) = update { it.copy(confidenceScore = score.coerceIn(0f, 1f)) }
    fun setGlobalBreaker(tripped: Boolean) = update { it.copy(globalBreakerTripped = tripped) }

    fun globalAnalysisReset(reason: String, confidence: Float) = update {
        it.copy(
            shiva = ModuleHealth.LEARNING,
            ganesha = ModuleHealth.LEARNING,
            krishna = ModuleHealth.LEARNING,
            arjuna = ModuleHealth.LEARNING,
            observedRtp = null,
            validSpins = 0,
            invalidSpins = 0,
            zeroWinRatePercent = null,
            currentLossStreak = 0,
            latencyAnomalies = 0,
            configDrifts = 0,
            volatileConfigChanges = 0,
            completeRounds = 0,
            partialRounds = 0,
            balanceUpdates = 0,
            configurationObservations = 0,
            outcomeOnlyObservations = 0,
            proofGrade = ProofGrade.P0_INCOMPLETE,
            proofExplanation = "Analysis reset; new evidence baseline required",
            confidenceScore = confidence.coerceIn(0f, 1f),
            globalAnalysisResets = it.globalAnalysisResets + 1,
            globalBreakerTripped = true,
            alerts = listOf("Analysis state reset after low evidence confidence: ${reason.take(140)}")
        )
    }

    fun latencyAnomaly(message: String, critical: Boolean) = update {
        it.copy(
            ganesha = if (critical) ModuleHealth.CRITICAL else ModuleHealth.WARNING,
            latencyAnomalies = it.latencyAnomalies + 1,
            alerts = pushAlert(it.alerts, message)
        )
    }

    fun timingObserved() = update {
        it.copy(ganesha = if (it.ganesha == ModuleHealth.CRITICAL) it.ganesha else ModuleHealth.ACTIVE)
    }

    fun configDrift(message: String, semantic: Boolean) = update {
        it.copy(
            krishna = if (semantic) ModuleHealth.CRITICAL else maxHealth(it.krishna, ModuleHealth.WARNING),
            configDrifts = if (semantic) it.configDrifts + 1 else it.configDrifts,
            volatileConfigChanges = if (semantic) it.volatileConfigChanges else it.volatileConfigChanges + 1,
            alerts = pushAlert(it.alerts, message)
        )
    }

    fun captureGap(message: String) = update {
        it.copy(
            captureGaps = it.captureGaps + 1,
            pageCoverage = if (it.pageCoverage == PageCoverage.FULL) PageCoverage.PARTIAL else it.pageCoverage,
            proofGrade = ProofGrade.P0_INCOMPLETE,
            proofExplanation = "Capture gap: ${message.take(180)}",
            alerts = pushAlert(it.alerts, message)
        )
    }

    fun arjuna(
        rtp: Double?, valid: Int, invalid: Int, zeroWinRatePercent: Double?, currentLossStreak: Int,
        health: ModuleHealth, message: String? = null
    ) = update {
        it.copy(
            observedRtp = rtp,
            validSpins = valid,
            invalidSpins = invalid,
            zeroWinRatePercent = zeroWinRatePercent,
            currentLossStreak = currentLossStreak,
            arjuna = health,
            alerts = message?.let { alert -> pushAlert(it.alerts, alert) } ?: it.alerts
        )
    }

    fun echoFingerprint() = update {
        it.copy(echoFingerprints = it.echoFingerprints + 1, evidenceEvents = it.evidenceEvents + 1, lastEvidenceAtMs = System.currentTimeMillis())
    }
    fun echoRequestStructure() = update {
        it.copy(echoRequestStructures = it.echoRequestStructures + 1, evidenceEvents = it.evidenceEvents + 1, lastEvidenceAtMs = System.currentTimeMillis())
    }
    fun echoRedirectBurst(message: String) = update {
        it.copy(echoRedirectBursts = it.echoRedirectBursts + 1, alerts = pushAlert(it.alerts, message))
    }

    fun echoOutcome(currentLossStreak: Int, health: ModuleHealth, message: String?) = update {
        // DOM-only outcomes are observations and never promote RTP/round readiness.
        it.copy(
            currentLossStreak = currentLossStreak.coerceAtLeast(0),
            alerts = message?.let { value -> pushAlert(it.alerts, value) } ?: it.alerts
        )
    }

    fun beaconSample(networkDeltaBytes: Long, batteryPercent: Int, touchRegularity: Float) = update {
        it.copy(
            beaconSamples = it.beaconSamples + 1,
            beaconNetworkDeltaBytes = networkDeltaBytes.coerceAtLeast(0L),
            beaconBatteryPercent = batteryPercent,
            beaconTouchRegularity = touchRegularity.coerceIn(0f, 1f)
        )
    }

    fun alert(message: String) = update { it.copy(alerts = pushAlert(it.alerts, message)) }

    private fun update(transform: (ShieldState) -> ShieldState) {
        mutable.update { derive(tag(transform(it))) }
    }

    private fun tag(state: ShieldState): ShieldState {
        val epoch = epochs.current()
        return state.copy(
            evidenceEpochId = epoch.id,
            evidenceEpochIndex = epoch.index,
            evidenceEpochStartedAtMs = epoch.startedAtMs
        )
    }

    private fun derive(state: ShieldState): ShieldState {
        val verdict = when {
            state.shiva == ModuleHealth.CRITICAL || state.krishna == ModuleHealth.CRITICAL || state.arjuna == ModuleHealth.CRITICAL -> OverallVerdict.STOP
            state.ganesha == ModuleHealth.WARNING || state.arjuna == ModuleHealth.WARNING || state.krishna == ModuleHealth.WARNING -> OverallVerdict.CAUTION
            state.ring == ShieldRing.BEACON || state.captureStatus == CaptureStatus.DEGRADED -> OverallVerdict.DEGRADED
            state.pageCoverage == PageCoverage.FULL && state.completeRounds >= 20 && state.captureGaps == 0 && state.confidenceScore >= 0.60f -> OverallVerdict.RELIABLE
            else -> OverallVerdict.LEARNING
        }
        return state.copy(verdict = verdict)
    }

    private fun keepCriticalElseLearning(value: ModuleHealth): ModuleHealth = if (value == ModuleHealth.CRITICAL) value else ModuleHealth.LEARNING
    private fun maxHealth(a: ModuleHealth, b: ModuleHealth): ModuleHealth = if (a.ordinal >= b.ordinal) a else b
    private fun maxProof(a: ProofGrade, b: ProofGrade): ProofGrade = if (a.ordinal >= b.ordinal) a else b
    private fun pushAlert(existing: List<String>, message: String): List<String> =
        (listOf(message.take(240)) + existing).distinct().take(8)
}
