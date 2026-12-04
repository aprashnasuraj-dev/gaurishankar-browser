package com.gaurishankar.pantheon.proofshield.adaptive

import java.security.MessageDigest

enum class ProviderAdapterStatus {
    NEW,
    OBSERVING,
    LEARNING,
    ROUND_CANDIDATE,
    VALIDATED,
    DEGRADED,
    DRIFT_DETECTED,
    UNSUPPORTED
}



enum class CanonicalField {
    ROUND_ID,
    WAGER,
    PAYOUT,
    BALANCE_BEFORE,
    BALANCE_AFTER,
    CURRENCY,
    GAME_ID,
    FEATURE_MODE,
    SETTLEMENT_ID,
    SETTLEMENT_STATUS
}

data class FieldHypothesis(
    val path: String,
    val canonicalField: CanonicalField,
    val lexicalScore: Double,
    val typeScore: Double,
    val behavioralScore: Double,
    val reconciliationScore: Double,
    val observations: Long,
    val contradictions: Long,
    val confidence: Double
) {
    fun bounded(): FieldHypothesis = copy(
        path = path.lowercase().take(512),
        lexicalScore = lexicalScore.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0,
        typeScore = typeScore.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0,
        behavioralScore = behavioralScore.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0,
        reconciliationScore = reconciliationScore.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0,
        observations = observations.coerceAtLeast(0L),
        contradictions = contradictions.coerceAtLeast(0L),
        confidence = confidence.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
    )
}

enum class ObservedPayloadFormat {
    JSON,
    UTF8_TEXT,
    FORM_URLENCODED,
    CBOR,
    MESSAGE_PACK,
    PROTOBUF_LIKE,
    BASE64_OR_HEX,
    COMPRESSED,
    ENCRYPTED_OR_OPAQUE,
    UNKNOWN_BINARY,
    METADATA_ONLY
}

/** Composite local identity. Blank optional signals remain explicit rather than fabricated. */
data class ProviderFingerprintKey(
    val topLevelOrigin: String,
    val frameOrigin: String = "",
    val certificateDigest: String = "",
    val scriptClusterDigest: String = "",
    val protocolSignature: String = ""
) {
    fun sanitized(): ProviderFingerprintKey = copy(
        topLevelOrigin = topLevelOrigin.lowercase().take(512),
        frameOrigin = frameOrigin.lowercase().take(512),
        certificateDigest = certificateDigest.lowercase().filter { it.isLetterOrDigit() }.take(128),
        scriptClusterDigest = scriptClusterDigest.lowercase().filter { it.isLetterOrDigit() }.take(128),
        protocolSignature = protocolSignature.lowercase().take(256)
    )

    fun stableId(): String {
        val clean = sanitized()
        val material = listOf(
            clean.topLevelOrigin,
            clean.frameOrigin,
            clean.certificateDigest,
            clean.scriptClusterDigest,
            clean.protocolSignature
        ).joinToString("\u001f")
        return MessageDigest.getInstance("SHA-256")
            .digest(material.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(32)
    }
}

data class EndpointEvidence(
    val pathPattern: String,
    val method: String = "UNKNOWN",
    val format: ObservedPayloadFormat = ObservedPayloadFormat.METADATA_ONLY,
    val observations: Long = 0L,
    val correlatedResponses: Long = 0L,
    val lastSeenMs: Long = 0L
) {
    fun bounded(): EndpointEvidence = copy(
        pathPattern = pathPattern.take(256),
        method = method.uppercase().take(16),
        observations = observations.coerceAtLeast(0L),
        correlatedResponses = correlatedResponses.coerceIn(0L, observations.coerceAtLeast(0L)),
        lastSeenMs = lastSeenMs.coerceAtLeast(0L)
    )
}

data class AdapterEvidenceMetrics(
    val endpointObservations: Long = 0L,
    val repeatedEndpointObservations: Long = 0L,
    val stableFieldObservations: Long = 0L,
    val requestResponseCorrelations: Long = 0L,
    val completeRounds: Long = 0L,
    val reconciledRounds: Long = 0L,
    val stableSchemaObservations: Long = 0L,
    val contradictions: Long = 0L,
    val criticalSchemaDrifts: Long = 0L,
    val unsupportedObservations: Long = 0L
) {
    fun bounded(): AdapterEvidenceMetrics = copy(
        endpointObservations = endpointObservations.coerceAtLeast(0L),
        repeatedEndpointObservations = repeatedEndpointObservations.coerceIn(0L, endpointObservations.coerceAtLeast(0L)),
        stableFieldObservations = stableFieldObservations.coerceAtLeast(0L),
        requestResponseCorrelations = requestResponseCorrelations.coerceAtLeast(0L),
        completeRounds = completeRounds.coerceAtLeast(0L),
        reconciledRounds = reconciledRounds.coerceIn(0L, completeRounds.coerceAtLeast(0L)),
        stableSchemaObservations = stableSchemaObservations.coerceAtLeast(0L),
        contradictions = contradictions.coerceAtLeast(0L),
        criticalSchemaDrifts = criticalSchemaDrifts.coerceAtLeast(0L),
        unsupportedObservations = unsupportedObservations.coerceAtLeast(0L)
    )
}

data class AdapterConfidence(
    val endpointRecurrence: Double,
    val stableSemanticFields: Double,
    val requestResponseCorrelation: Double,
    val roundReconstruction: Double,
    val balanceReconciliation: Double,
    val schemaStability: Double,
    val contradictionPenalty: Double,
    val overall: Double,
    val mandatoryValidationGatesPassed: Boolean
)


data class ProviderAdapterRevision(
    val version: Long,
    val status: ProviderAdapterStatus,
    val overallConfidence: Double,
    val validationGatesPassed: Boolean,
    val endpointPatterns: Int,
    val completeRounds: Long,
    val reconciledRounds: Long,
    val contradictions: Long,
    val criticalSchemaDrifts: Long,
    val lastSeenMs: Long,
    val reason: String
)


data class LearnedProviderAdapter(
    val id: String,
    val key: ProviderFingerprintKey,
    val status: ProviderAdapterStatus,
    val endpoints: Map<String, EndpointEvidence> = emptyMap(),
    val formats: Set<ObservedPayloadFormat> = emptySet(),
    val fieldHypotheses: Map<CanonicalField, FieldHypothesis> = emptyMap(),
    val schemaTypes: Map<String, String> = emptyMap(),
    val metrics: AdapterEvidenceMetrics = AdapterEvidenceMetrics(),
    val confidence: AdapterConfidence,
    val version: Long = 1L,
    val createdAtMs: Long,
    val lastSeenMs: Long,
    val revisionHistory: List<ProviderAdapterRevision> = emptyList()
)
