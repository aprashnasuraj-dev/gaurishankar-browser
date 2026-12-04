package com.gaurishankar.pantheon.proofshield

import java.net.URI

/** Capture origin of an observation. INTERNAL is reserved for Shield-derived events. */
enum class EvidenceSource { PRIME, ECHO, BEACON, INTERNAL }

enum class ConfidenceBasis {
    PRODUCER_DECLARED,
    STRUCTURE_ONLY,
    REQUEST_RESPONSE_CORRELATED,
    ROUND_RECONSTRUCTED,
    BALANCE_RECONCILED,
    CRYPTOGRAPHICALLY_VERIFIED
}

enum class CoverageLimitation {
    CAPTURE_UNAVAILABLE,
    CAPTURE_TRUNCATED,
    METADATA_ONLY,
    OPAQUE_PAYLOAD,
    CROSS_ORIGIN_FRAME,
    UNKNOWN_EVENT_TYPE,
    MISSING_ROUND_ID,
    MISSING_WAGER,
    MISSING_PAYOUT,
    MISSING_BALANCE,
    UNVERIFIED_PROVIDER,
    UNSUPPORTED_GAME_GEOMETRY
}

data class EvidenceConfidence(
    val score: Double,
    val basis: Set<ConfidenceBasis> = emptySet()
) {
    init { require(score.isFinite() && score in 0.0..1.0) { "confidence must be finite and within 0..1" } }
}

data class CanonicalEventContext(
    val eventId: String,
    val sessionId: String,
    val journeyId: String,
    val timestampMs: Long,
    val source: EvidenceSource,
    val origin: String?,
    val frameId: String,
    val documentId: String,
    val confidence: EvidenceConfidence,
    val limitations: Set<CoverageLimitation>,
    val priority: EvidencePriority,
    val legacyType: String
)

/**
 * Compiler-enforced event categories used at the capture/analysis boundary.
 *
 * The legacy ShieldEvent remains at browser-facing producers during the staged migration. All new
 * downstream features must consume this hierarchy or CanonicalEvidence, never branch on raw strings.
 */
sealed interface CanonicalEvent {
    val context: CanonicalEventContext
}

data class NavigationObserved(
    override val context: CanonicalEventContext,
    val url: String
) : CanonicalEvent

data class TransportObserved(
    override val context: CanonicalEventContext,
    val url: String,
    val requestId: String,
    val direction: TransportDirection,
    val durationMs: Long?
) : CanonicalEvent

enum class TransportDirection { REQUEST, RESPONSE, BIDIRECTIONAL, UNKNOWN }

data class PayloadObserved(
    override val context: CanonicalEventContext,
    val url: String,
    val requestId: String,
    val payloadKind: PayloadKind,
    val capturedBytes: Int,
    val payloadHash: String,
    val websocket: WebSocketMetadata?
) : CanonicalEvent

data class ConfigurationObserved(
    override val context: CanonicalEventContext,
    val url: String,
    val rulesVersion: String
) : CanonicalEvent

data class BalanceObserved(
    override val context: CanonicalEventContext,
    val roundId: String?,
    val balance: Double?
) : CanonicalEvent

data class RoundCandidateObserved(
    override val context: CanonicalEventContext,
    val roundId: String?,
    val wager: Double?,
    val payout: Double?,
    val outcomeClass: String,
    val valid: Boolean
) : CanonicalEvent

data class FinancialRoundCompleted(
    override val context: CanonicalEventContext,
    val roundId: String,
    val wager: Double,
    val payout: Double
) : CanonicalEvent

data class SettlementObserved(
    override val context: CanonicalEventContext,
    val roundId: String?,
    val settlementType: String
) : CanonicalEvent

data class CaptureGapObserved(
    override val context: CanonicalEventContext,
    val reason: String
) : CanonicalEvent

data class EngineFailureObserved(
    override val context: CanonicalEventContext,
    val stage: String,
    val reason: String
) : CanonicalEvent

data class SchemaDriftObserved(
    override val context: CanonicalEventContext,
    val schemaRole: String,
    val reason: String
) : CanonicalEvent

data class ProviderIdentityObserved(
    override val context: CanonicalEventContext,
    val providerId: String,
    val host: String
) : CanonicalEvent

data class IntegrityContradiction(
    override val context: CanonicalEventContext,
    val contradictionType: String,
    val reason: String
) : CanonicalEvent

data class TelemetryObserved(
    override val context: CanonicalEventContext,
    val telemetryType: String
) : CanonicalEvent

/** One source of truth for legacy event classification during migration. */
object CanonicalEventTaxonomy {
    private val settlementTypes = setOf("round_settlement", "round_commitment", "round_reveal")
    private val roundTypes = setOf("spin_observation", "spin_invalid", "spin_partial", "round_fact", "echo_outcome")
    private val payloadTypes = setOf("http_response", "echo_response", "websocket_frame")
    private val transportTypes = setOf("http_request", "web_request_start", "web_request_complete", "web_request_error", "echo_request_structure", "echo_latency")
    private val configurationTypes = setOf("config_snapshot", "paytable", "manifest")
    private val captureGapTypes = setOf("capture_loss", "capture_gap", "proof_coverage")
    private val engineFailureTypes = setOf("engine_failure", "probe_error", "echo_failure")
    private val schemaDriftTypes = setOf("schema_drift", "config_drift")
    private val contradictionTypes = setOf("integrity_contradiction", "settlement_contradiction", "balance_mismatch")

    fun priorityOfLegacyType(type: String): EvidencePriority = when (type) {
        in settlementTypes,
        "balance_update",
        in captureGapTypes,
        in engineFailureTypes,
        in contradictionTypes,
        "round_fact" -> EvidencePriority.CRITICAL

        in roundTypes,
        in payloadTypes,
        in transportTypes,
        in configurationTypes,
        in schemaDriftTypes,
        "provider_identity",
        "navigation" -> EvidencePriority.NORMAL

        else -> EvidencePriority.TELEMETRY
    }

    fun canonicalize(
        legacyType: String,
        eventId: String,
        sessionId: String,
        journeyId: String,
        timestampMs: Long,
        source: EvidenceSource,
        url: String,
        frameId: String,
        documentId: String,
        requestId: String,
        roundId: String,
        rulesVersion: String,
        wager: Double?,
        payout: Double?,
        balance: Double?,
        outcomeClass: String,
        valid: Boolean,
        payloadKind: PayloadKind,
        capturedBytes: Int,
        payloadHash: String,
        websocket: WebSocketMetadata?,
        durationMs: Long?,
        reason: String,
        declaredConfidence: Double,
        captureUnavailable: Boolean,
        captureLimited: Boolean
    ): CanonicalEvent {
        val normalizedType = legacyType.take(80)
        val limitations = linkedSetOf<CoverageLimitation>()
        if (captureUnavailable) limitations += CoverageLimitation.CAPTURE_UNAVAILABLE
        if (captureLimited) limitations += CoverageLimitation.CAPTURE_TRUNCATED
        if (payloadKind == PayloadKind.METADATA_ONLY || payloadKind == PayloadKind.NONE) limitations += CoverageLimitation.METADATA_ONLY
        if (payloadKind == PayloadKind.WEBSOCKET_BINARY && capturedBytes == 0) limitations += CoverageLimitation.OPAQUE_PAYLOAD
        if (normalizedType in roundTypes || normalizedType in settlementTypes || normalizedType == "balance_update") {
            if (roundId.isBlank()) limitations += CoverageLimitation.MISSING_ROUND_ID
        }
        if (normalizedType in roundTypes) {
            if (wager == null) limitations += CoverageLimitation.MISSING_WAGER
            if (payout == null) limitations += CoverageLimitation.MISSING_PAYOUT
        }
        val known = normalizedType == "navigation" || normalizedType in settlementTypes || normalizedType in roundTypes ||
            normalizedType in payloadTypes || normalizedType in transportTypes || normalizedType in configurationTypes ||
            normalizedType in captureGapTypes || normalizedType in engineFailureTypes || normalizedType in schemaDriftTypes ||
            normalizedType in contradictionTypes || normalizedType in setOf("balance_update", "provider_identity")
        if (!known) limitations += CoverageLimitation.UNKNOWN_EVENT_TYPE

        val context = CanonicalEventContext(
            eventId = eventId.take(192),
            sessionId = sessionId.take(160),
            journeyId = journeyId.take(160),
            timestampMs = timestampMs.coerceAtLeast(0L),
            source = source,
            origin = origin(url),
            frameId = frameId.take(160),
            documentId = documentId.take(160),
            confidence = EvidenceConfidence(declaredConfidence.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0, setOf(ConfidenceBasis.PRODUCER_DECLARED)),
            limitations = limitations,
            priority = priorityOfLegacyType(normalizedType),
            legacyType = normalizedType
        )

        return when {
            normalizedType == "navigation" -> NavigationObserved(context, url.take(4096))
            normalizedType in transportTypes -> TransportObserved(
                context = context,
                url = url.take(4096),
                requestId = requestId.take(192),
                direction = when (normalizedType) {
                    "http_request", "web_request_start", "echo_request_structure" -> TransportDirection.REQUEST
                    "web_request_complete", "web_request_error", "echo_latency" -> TransportDirection.RESPONSE
                    else -> TransportDirection.UNKNOWN
                },
                durationMs = durationMs
            )
            normalizedType in payloadTypes -> PayloadObserved(context, url.take(4096), requestId.take(192), payloadKind, capturedBytes.coerceAtLeast(0), payloadHash.take(128), websocket)
            normalizedType in configurationTypes -> ConfigurationObserved(context, url.take(4096), rulesVersion.take(160))
            normalizedType == "balance_update" -> BalanceObserved(context, roundId.ifBlank { null }, balance)
            normalizedType in setOf("round_fact", "spin_observation") && valid && roundId.isNotBlank() && wager != null && payout != null ->
                FinancialRoundCompleted(context.copy(priority = EvidencePriority.CRITICAL), roundId.take(160), wager, payout)
            normalizedType in roundTypes -> RoundCandidateObserved(context, roundId.ifBlank { null }, wager, payout, outcomeClass.take(32), valid)
            normalizedType in settlementTypes -> SettlementObserved(context, roundId.ifBlank { null }, normalizedType)
            normalizedType in captureGapTypes -> CaptureGapObserved(context, reason.take(240))
            normalizedType in engineFailureTypes -> EngineFailureObserved(context, normalizedType, reason.take(240))
            normalizedType in schemaDriftTypes -> SchemaDriftObserved(context, "unknown", reason.take(240))
            normalizedType == "provider_identity" -> ProviderIdentityObserved(context, reason.take(160), context.origin.orEmpty())
            normalizedType in contradictionTypes -> IntegrityContradiction(context, normalizedType, reason.take(240))
            else -> TelemetryObserved(context, normalizedType)
        }
    }

    private fun origin(url: String): String? = runCatching {
        val uri = URI(url.take(4096))
        val scheme = uri.scheme?.lowercase() ?: return@runCatching null
        val host = uri.host?.lowercase() ?: return@runCatching null
        val port = if (uri.port >= 0) ":${uri.port}" else ""
        "$scheme://$host$port"
    }.getOrNull()
}
