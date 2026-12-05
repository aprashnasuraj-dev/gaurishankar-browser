package com.gaurishankar.pantheon

import com.gaurishankar.pantheon.proofshield.DecoderLevel
import com.gaurishankar.pantheon.proofshield.ProofGrade

enum class ModuleId { SHIVA, GANESHA, KRISHNA, ARJUNA }
enum class ModuleHealth { LEARNING, ACTIVE, WARNING, CRITICAL }
enum class CaptureStatus { DISABLED, INSTALLING, READY, DEGRADED }
enum class ShieldRing { PRIME, ECHO, BEACON }
enum class EngineHealth { STARTING, READY, DEGRADED, FAILED }
enum class PageCoverage { NO_PAGE, ENGINE_ONLY, METADATA_ONLY, PARTIAL, FULL }

enum class OverallVerdict(val label: String) {
    LEARNING("SHIELD LEARNING"),
    RELIABLE("EVIDENCE RELIABLE"),
    CAUTION("CAUTION — REVIEW FINDINGS"),
    DEGRADED("LIMITED EVIDENCE — SYSTEM MONITORING ACTIVE"),
    STOP("STOP AND REVIEW — CRITICAL INTEGRITY FINDING")
}

data class EvidenceEpoch(
    val id: String,
    val index: Long,
    val startedAtMs: Long,
    val expiresAtMs: Long
)

data class ShieldState(
    val captureStatus: CaptureStatus = CaptureStatus.INSTALLING,
    val ring: ShieldRing = ShieldRing.BEACON,
    val engineMessage: String = "Hydra starting",
    val engineHealth: EngineHealth = EngineHealth.STARTING,
    val engineStage: String = "router_start",
    val engineFailure: String = "",
    val activeUrl: String = "about:blank",
    val pageCoverage: PageCoverage = PageCoverage.NO_PAGE,
    val shiva: ModuleHealth = ModuleHealth.LEARNING,
    val ganesha: ModuleHealth = ModuleHealth.LEARNING,
    val krishna: ModuleHealth = ModuleHealth.LEARNING,
    val arjuna: ModuleHealth = ModuleHealth.LEARNING,
    val observedRtp: Double? = null,
    val validSpins: Int = 0,
    val invalidSpins: Int = 0,
    val zeroWinRatePercent: Double? = null,
    val currentLossStreak: Int = 0,
    val latencyAnomalies: Int = 0,
    val configDrifts: Int = 0,
    val volatileConfigChanges: Int = 0,
    val captureGaps: Int = 0,
    val evidenceEvents: Int = 0,
    val lastEvidenceAtMs: Long = 0L,
    val lastMeaningfulEventAtMs: Long = 0L,
    val decodedPayloads: Int = 0,
    val opaquePayloads: Int = 0,
    val decoderLevel: DecoderLevel = DecoderLevel.D0_METADATA,
    val completeRounds: Int = 0,
    val partialRounds: Int = 0,
    val balanceUpdates: Int = 0,
    val configurationObservations: Int = 0,
    val outcomeOnlyObservations: Int = 0,
    val websocketFrames: Long = 0L,
    val sensitiveWebsocketFrames: Long = 0L,
    val lastWebsocketFrameAtMs: Long = 0L,
    val lastWebsocketFrameBytes: Int = 0,
    val lastWebsocketFrameHash: String = "",
    val lastWebsocketHashComplete: Boolean = false,
    val lastWebsocketDirection: String = "",
    val lastWebsocketPayloadKind: String = "",
    val proofGrade: ProofGrade = ProofGrade.P0_INCOMPLETE,
    val proofExplanation: String = "No complete round evidence collected",
    val providerIdentity: String = "unknown",
    val providerHost: String = "",
    val providerAdapterId: String = "",
    val providerAdapterStatus: String = "NEW",
    val providerAdapterConfidence: Float = 0.0f,
    val providerValidationGatesPassed: Boolean = false,
    val providerEndpointPatterns: Int = 0,
    val providerObservedFormats: String = "",
    val providerAdapterVersion: Long = 0L,
    val providerReconciledRounds: Long = 0L,
    val providerPersistenceHealthy: Boolean = true,
    val providerPersistenceMessage: String = "",
    val providerPersistedAdapters: Int = 0,
    val providerMappedFields: Int = 0,
    val providerSchemaPaths: Int = 0,
    val providerLastRevisionReason: String = "",
    val providerFinancialAnalysisSuspended: Boolean = false,
    val providerSuppressedFinancialEvents: Long = 0L,
    val ingressTelemetryShed: Long = 0L,
    val ingressNormalRejected: Long = 0L,
    val ingressCriticalRejected: Long = 0L,
    val confidenceScore: Float = 0.50f,
    val globalAnalysisResets: Int = 0,
    val globalBreakerTripped: Boolean = false,
    val evidenceEpochId: String = "boot",
    val evidenceEpochIndex: Long = 0L,
    val evidenceEpochStartedAtMs: Long = 0L,
    val echoFingerprints: Int = 0,
    val echoRequestStructures: Int = 0,
    val echoRedirectBursts: Int = 0,
    val beaconSamples: Int = 0,
    val beaconNetworkDeltaBytes: Long = 0L,
    val beaconBatteryPercent: Int = -1,
    val beaconTouchRegularity: Float = 0.5f,
    val alerts: List<String> = emptyList(),
    val verdict: OverallVerdict = OverallVerdict.LEARNING
)

data class ShieldEvent(
    val type: String,
    val sourceEventId: String = "",
    val url: String = "",
    val requestId: String = "",
    val sessionId: String = "",
    val journeyId: String = "",
    val frameId: String = "",
    val documentId: String = "",
    val roundId: String = "",
    val rulesVersion: String = "",
    val category: String = "",
    val durationMs: Long = -1L,
    val timestampMs: Long = 0L,
    val body: String? = null,
    val captureLimited: Boolean = false,
    val captureUnavailable: Boolean = false,
    val api: String = "",
    val bet: Double? = null,
    val win: Double? = null,
    val outcomeClass: String = "UNKNOWN",
    val extractionConfidence: Double = 1.0,
    val valid: Boolean = true,
    val reason: String = "",
    val topFrame: Boolean = true,
    val payloadKind: String = "",
    val websocketDirection: String = "",
    val websocketOpcode: Int = -1,
    val websocketPayloadLength: Int = 0,
    val websocketPayloadHash: String = "",
    val websocketHashedBytes: Int = 0,
    val websocketHashComplete: Boolean = false,
    val sensitiveRedacted: Boolean = false
)

enum class ConfidenceComponent { SHIVA, EPOCH, GANESHA, KRISHNA, ARJUNA, ECHO, BEACON }

data class ConfidenceUpdate(
    val score: Float,
    val tripGlobalBreaker: Boolean
)
