package com.gaurishankar.pantheon.proofshield.adaptive

import com.gaurishankar.pantheon.ShieldEvent
import com.gaurishankar.pantheon.proofshield.DecodedPayload
import com.gaurishankar.pantheon.proofshield.DecoderLevel
import com.gaurishankar.pantheon.proofshield.RoundFact
import java.net.URI
import java.util.LinkedHashMap
import kotlin.math.abs
import kotlin.math.max

/** A bounded projection safe for HUD, diagnostics, and persistence metadata. */
data class ProviderLearningSnapshot(
    val adapterId: String = "",
    val status: ProviderAdapterStatus = ProviderAdapterStatus.NEW,
    val confidence: Double = 0.0,
    val validationGatesPassed: Boolean = false,
    val endpointPatterns: Int = 0,
    val formats: Set<ObservedPayloadFormat> = emptySet(),
    val completeRounds: Long = 0L,
    val reconciledRounds: Long = 0L,
    val version: Long = 0L,
    val persistenceHealthy: Boolean = true,
    val persistenceMessage: String = "",
    val persistedAdapters: Int = 0,
    val mappedFields: Int = 0,
    val schemaPaths: Int = 0,
    val lastRevisionReason: String = ""
)

/**
 * Provider-neutral, deterministic adapter learner.
 *
 * It retains only structural endpoint metadata, bounded request identifiers, formats, and evidence
 * counters. It never stores bodies, headers, cookies, credentials, or query values.
 */
class ProviderAdaptiveLearner(
    private val registry: ProviderAdaptiveRegistry = ProviderAdaptiveRegistry(),
    private val maxPendingRequests: Int = 256
) {
    private val semanticLearner = ProviderSemanticLearner()
    private val pendingRequests = object : LinkedHashMap<String, Long>(maxPendingRequests.coerceAtLeast(1), 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > maxPendingRequests.coerceAtLeast(1)
    }
    private var activeKey: ProviderFingerprintKey? = null
    private var activeAdapterId: String = ""

    @Synchronized
    fun observeNavigation(url: String, timestampMs: Long): ProviderLearningSnapshot? {
        val origin = originOf(url) ?: return null
        pendingRequests.clear()
        val key = ProviderFingerprintKey(topLevelOrigin = origin)
        activeKey = key
        val adapter = registry.observeEndpoint(
            key,
            EndpointObservation(
                url = url,
                method = "GET",
                format = ObservedPayloadFormat.METADATA_ONLY,
                requestResponseCorrelated = false,
                timestampMs = timestampMs
            )
        )
        activeAdapterId = adapter.id
        return adapter.toSnapshot()
    }

    @Synchronized
    fun observeEvent(event: ShieldEvent, decoded: DecodedPayload?): ProviderLearningSnapshot? {
        if (event.type == "navigation") return snapshot()
        val eventOrigin = originOf(event.url)
        val base = activeKey ?: eventOrigin?.let { ProviderFingerprintKey(topLevelOrigin = it) } ?: return snapshot()
        val key = if (!event.topFrame && eventOrigin != null && eventOrigin != base.topLevelOrigin) {
            base.copy(frameOrigin = eventOrigin)
        } else base
        val requestId = event.requestId.take(128)
        val isRequest = event.type in REQUEST_TYPES
        val isResponse = event.type in RESPONSE_TYPES
        if (isRequest && requestId.isNotBlank()) pendingRequests[requestId] = event.timestampMs
        val correlated = isResponse && requestId.isNotBlank() && pendingRequests.remove(requestId) != null
        var adapter = registry.observeEndpoint(
            key,
            EndpointObservation(
                url = event.url.ifBlank { key.frameOrigin.ifBlank { key.topLevelOrigin } },
                method = methodFor(event),
                format = observedFormat(event, decoded),
                requestResponseCorrelated = correlated,
                timestampMs = event.timestampMs
            )
        )
        val structured = decoded?.structured
        if (structured != null) {
            semanticLearner.analyze(adapter, event, structured)?.let { observation ->
                adapter = registry.recordSemanticObservation(adapter.id, observation, event.timestampMs) ?: adapter
            }
        }
        if (key == activeKey || activeAdapterId.isBlank()) activeAdapterId = adapter.id
        return adapter.toSnapshot()
    }

    @Synchronized
    fun recordRound(fact: RoundFact): ProviderLearningSnapshot? {
        val id = activeAdapterId.ifBlank { return snapshot() }
        val reconciled = isBalanceReconciled(fact)
        return registry.recordRound(id, reconciled, fact.timestampMs)?.toSnapshot() ?: snapshot()
    }

    @Synchronized
    fun recordSemanticEvidence(stableFields: Long, stableSchema: Boolean, timestampMs: Long): ProviderLearningSnapshot? {
        val id = activeAdapterId.ifBlank { return snapshot() }
        return registry.recordSemanticEvidence(id, stableFields, stableSchema, timestampMs)?.toSnapshot() ?: snapshot()
    }

    @Synchronized
    fun recordContradiction(criticalSchemaDrift: Boolean, timestampMs: Long): ProviderLearningSnapshot? {
        val id = activeAdapterId.ifBlank { return snapshot() }
        return registry.recordContradiction(id, criticalSchemaDrift, timestampMs)?.toSnapshot() ?: snapshot()
    }

    @Synchronized fun snapshot(): ProviderLearningSnapshot? =
        activeAdapterId.takeIf(String::isNotBlank)?.let(registry::adapter)?.toSnapshot()

    @Synchronized
    fun resetPage() {
        pendingRequests.clear()
        registry.flush()
    }

    @Synchronized
    fun resetJourney() {
        pendingRequests.clear()
        registry.flush()
        activeKey = null
        activeAdapterId = ""
    }

    @Synchronized fun registrySize(): Int = registry.size()
    @Synchronized fun flush(): Result<Unit> = registry.flush()

    private fun LearnedProviderAdapter.toSnapshot(): ProviderLearningSnapshot {
        val persistence = registry.persistenceSnapshot()
        return ProviderLearningSnapshot(
            adapterId = id,
            status = status,
            confidence = confidence.overall,
            validationGatesPassed = confidence.mandatoryValidationGatesPassed,
            endpointPatterns = endpoints.size,
            formats = formats.toSet(),
            completeRounds = metrics.completeRounds,
            reconciledRounds = metrics.reconciledRounds,
            version = version,
            persistenceHealthy = persistence.healthy,
            persistenceMessage = persistence.message,
            persistedAdapters = persistence.persistedAdapters,
            mappedFields = fieldHypotheses.size,
            schemaPaths = schemaTypes.size,
            lastRevisionReason = revisionHistory.lastOrNull()?.reason.orEmpty()
        )
    }

    private fun methodFor(event: ShieldEvent): String = when {
        event.type == "websocket_frame" -> "WS_${event.websocketDirection.uppercase().take(8).ifBlank { "FRAME" }}"
        event.type in REQUEST_TYPES -> "REQUEST"
        event.type in RESPONSE_TYPES -> "RESPONSE"
        else -> event.type.uppercase().take(16).ifBlank { "OBSERVE" }
    }

    private fun observedFormat(event: ShieldEvent, decoded: DecodedPayload?): ObservedPayloadFormat {
        val path = decoded?.decoderPath.orEmpty().map(String::lowercase)
        return when {
            event.payloadKind.contains("JSON", true) || decoded?.structured is Map<*, *> || decoded?.structured is List<*> -> ObservedPayloadFormat.JSON
            path.any { it == "form" } -> ObservedPayloadFormat.FORM_URLENCODED
            path.any { it == "gzip" || it == "deflate" } -> ObservedPayloadFormat.COMPRESSED
            path.any { it == "base64" || it == "hex" } -> ObservedPayloadFormat.BASE64_OR_HEX
            decoded?.level == DecoderLevel.D3_TYPED_BINARY -> when {
                path.any { it.contains("cbor") } -> ObservedPayloadFormat.CBOR
                path.any { it.contains("messagepack") || it.contains("msgpack") } -> ObservedPayloadFormat.MESSAGE_PACK
                else -> ObservedPayloadFormat.PROTOBUF_LIKE
            }
            decoded?.level == DecoderLevel.D4_OPAQUE_ENVELOPE -> ObservedPayloadFormat.ENCRYPTED_OR_OPAQUE
            event.payloadKind.contains("TEXT", true) || decoded?.text != null -> ObservedPayloadFormat.UTF8_TEXT
            event.payloadKind.contains("BINARY", true) -> ObservedPayloadFormat.UNKNOWN_BINARY
            decoded == null -> ObservedPayloadFormat.METADATA_ONLY
            else -> ObservedPayloadFormat.UNKNOWN_BINARY
        }
    }

    private fun isBalanceReconciled(fact: RoundFact): Boolean {
        val before = fact.balanceBefore ?: return false
        val after = fact.balanceAfter ?: return false
        if (!before.isFinite() || !after.isFinite()) return false
        val expected = before - fact.bet + fact.win
        val tolerance = max(0.01, abs(expected) * 1e-6)
        return abs(expected - after) <= tolerance
    }

    private fun originOf(url: String): String? = runCatching {
        val uri = URI(url.take(4096))
        val scheme = uri.scheme?.lowercase()?.takeIf { it == "http" || it == "https" || it == "ws" || it == "wss" } ?: return null
        val host = uri.host?.lowercase()?.takeIf(String::isNotBlank) ?: return null
        val port = uri.port.takeIf { it >= 0 && !((scheme == "http" || scheme == "ws") && it == 80) && !((scheme == "https" || scheme == "wss") && it == 443) }
        "$scheme://$host${port?.let { ":$it" }.orEmpty()}"
    }.getOrNull()

    private companion object {
        val REQUEST_TYPES = setOf("http_request", "web_request_start")
        val RESPONSE_TYPES = setOf("http_response", "web_request_complete", "web_request_error", "echo_response")
    }
}
