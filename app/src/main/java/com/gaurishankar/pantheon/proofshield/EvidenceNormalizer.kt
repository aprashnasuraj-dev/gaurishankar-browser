package com.gaurishankar.pantheon.proofshield

import java.net.URI
import java.security.MessageDigest

class EvidenceNormalizer(
    private val normalPayloadLimit: Int = 4 * 1024,
    private val recognizedPayloadLimit: Int = 16 * 1024
) {
    fun normalize(sequence: Long, raw: RawEvidence, adapters: List<ProviderAdapter>): CanonicalEvidence {
        val adapter = adapters.firstOrNull { it.supports(raw.url, raw.type) }
        val roundId = raw.suppliedRoundId.ifBlank { adapter?.extractRoundId(raw).orEmpty() }.take(160)
        val rulesVersion = raw.suppliedRulesVersion.ifBlank { adapter?.extractRulesVersion(raw).orEmpty() }.take(160)
        val sessionId = raw.suppliedSessionId.ifBlank { stableId("session", raw.layer.name, host(raw.url), raw.requestId) }
        val journeyId = raw.suppliedJourneyId.ifBlank { stableId("journey", sessionId, host(raw.url)) }
        val frameId = raw.suppliedFrameId.ifBlank { if (raw.type.contains("frame", true)) stableId("frame", journeyId, raw.url) else "top" }
        val documentId = raw.suppliedDocumentId.ifBlank { stableId("document", journeyId, frameId, path(raw.url)) }
        val limit = if (raw.recognizedEndpoint || adapter != null) recognizedPayloadLimit else normalPayloadLimit
        val original = raw.payload?.size ?: 0
        val bounded = raw.payload?.copyOfRange(0, minOf(original, limit)) ?: ByteArray(0)
        val truncated = original > bounded.size || raw.captureLimited
        val payloadHash = if (bounded.isEmpty()) "" else sha256(bounded)

        val missing = linkedSetOf<String>()
        if (sessionId.isBlank()) missing += "sessionId"
        if (journeyId.isBlank()) missing += "journeyId"
        if (isRoundAnalysis(raw.type)) {
            if (roundId.isBlank()) missing += "roundId"
            if (rulesVersion.isBlank()) missing += "rulesVersion"
        }
        if (raw.captureUnavailable) missing += "payload"
        val coverage = when {
            raw.captureUnavailable || missing.isNotEmpty() -> CoverageState.MISSING
            truncated -> CoverageState.PARTIAL
            else -> CoverageState.COMPLETE
        }
        return CanonicalEvidence(
            sequence = sequence,
            sourceEventId = raw.sourceEventId.take(192),
            type = raw.type.take(80),
            layer = raw.layer,
            sessionId = sessionId,
            journeyId = journeyId,
            frameId = frameId,
            documentId = documentId,
            roundId = roundId,
            rulesVersion = rulesVersion,
            requestId = raw.requestId.take(192),
            url = raw.url.take(4096),
            timestampMs = raw.timestampMs.coerceAtLeast(0L),
            payloadKind = raw.payloadKind,
            payloadHash = payloadHash,
            capturedBytes = bounded.size,
            originalBytes = original,
            truncated = truncated,
            priority = raw.priority,
            coverage = coverage,
            analyzable = missing.isEmpty() && !raw.captureUnavailable,
            missingFields = missing,
            websocket = raw.websocket?.copy(
                payloadLength = raw.websocket.payloadLength.coerceAtLeast(0),
                payloadHash = raw.websocket.payloadHash.ifBlank { payloadHash }
            ),
            attributes = raw.attributes.entries.take(64).associate { it.key.take(64) to it.value.take(256) }
        )
    }

    private fun isRoundAnalysis(type: String): Boolean = type in setOf(
        "spin_observation", "spin_invalid", "echo_outcome", "round_settlement",
        "round_commitment", "round_reveal", "balance_update"
    )

    private fun host(url: String): String = runCatching { URI(url.take(4096)).host.orEmpty().lowercase() }.getOrDefault("")
    private fun path(url: String): String = runCatching { URI(url.take(4096)).path.orEmpty() }.getOrDefault("")
    private fun stableId(vararg values: String): String = sha256(values.joinToString("|").toByteArray()).take(32)
    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
}
