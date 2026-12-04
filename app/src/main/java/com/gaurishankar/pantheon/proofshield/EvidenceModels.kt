package com.gaurishankar.pantheon.proofshield

enum class ShieldId { SHIVA, INDRA, GANESHA, CHANDRA, SURYA, KRISHNA, LAKSHMI, ARJUNA, PARVATI }
enum class EvidencePriority { CRITICAL, NORMAL, TELEMETRY }
enum class CaptureLayer { PRIME, ECHO, BEACON }
enum class CoverageState { COMPLETE, PARTIAL, MISSING, DUPLICATE }
enum class PayloadKind { JSON, TEXT, WEBSOCKET_TEXT, WEBSOCKET_BINARY, METADATA_ONLY, NONE }
enum class WebSocketDirection { CLIENT_TO_SERVER, SERVER_TO_CLIENT, UNKNOWN }
enum class ProofGrade { P0_INCOMPLETE, P1_OBSERVATION, P2_INCOMPATIBILITY, P3_CAUSAL, P4_CRYPTOGRAPHIC, P5_INDEPENDENT }

data class WebSocketMetadata(
    val direction: WebSocketDirection = WebSocketDirection.UNKNOWN,
    val opcode: Int = -1,
    val payloadLength: Int = 0,
    val payloadHash: String = ""
)

data class RawEvidence(
    val sourceEventId: String,
    val type: String,
    val layer: CaptureLayer,
    val url: String = "",
    val requestId: String = "",
    val suppliedSessionId: String = "",
    val suppliedJourneyId: String = "",
    val suppliedFrameId: String = "",
    val suppliedDocumentId: String = "",
    val suppliedRoundId: String = "",
    val suppliedRulesVersion: String = "",
    val timestampMs: Long,
    val payload: ByteArray? = null,
    val payloadKind: PayloadKind = PayloadKind.NONE,
    val recognizedEndpoint: Boolean = false,
    val captureUnavailable: Boolean = false,
    val captureLimited: Boolean = false,
    val priority: EvidencePriority = EvidencePriority.NORMAL,
    val websocket: WebSocketMetadata? = null,
    val attributes: Map<String, String> = emptyMap()
)

data class CanonicalEvidence(
    val sequence: Long,
    val sourceEventId: String,
    val type: String,
    val layer: CaptureLayer,
    val sessionId: String,
    val journeyId: String,
    val frameId: String,
    val documentId: String,
    val roundId: String,
    val rulesVersion: String,
    val requestId: String,
    val url: String,
    val timestampMs: Long,
    val payloadKind: PayloadKind,
    val payloadHash: String,
    val capturedBytes: Int,
    val originalBytes: Int,
    val truncated: Boolean,
    val priority: EvidencePriority,
    val coverage: CoverageState,
    val analyzable: Boolean,
    val missingFields: Set<String>,
    val websocket: WebSocketMetadata?,
    val attributes: Map<String, String>
)

data class EvidenceLossSnapshot(
    val duplicateEvents: Long = 0,
    val criticalRejected: Long = 0,
    val normalDropped: Long = 0,
    val telemetryDropped: Long = 0,
    val listenerFailures: Long = 0
)

data class CoverageEntry(
    val eventType: String,
    val complete: Long,
    val partial: Long,
    val missing: Long,
    val duplicate: Long
)

data class EvidenceBusSnapshot(
    val accepted: Long,
    val queueCritical: Int,
    val queueNormal: Int,
    val queueTelemetry: Int,
    val losses: EvidenceLossSnapshot,
    val coverage: List<CoverageEntry>
)

interface ProviderAdapter {
    val adapterId: String
    val version: Int
    fun supports(url: String, type: String): Boolean
    fun extractRoundId(raw: RawEvidence): String?
    fun extractRulesVersion(raw: RawEvidence): String?
}
