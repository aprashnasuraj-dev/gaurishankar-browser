package com.gaurishankar.pantheon

import java.util.Locale

/**
 * Bounded, credential-free projection of provider learning for signed manifests and incident exports.
 * It contains only aggregate state already exposed by [ShieldState]; no URLs, payloads, headers, tokens,
 * cookies, or field values are retained.
 */
data class ProviderAdaptiveExportSummary(
    val adapterId: String,
    val status: String,
    val estimatedConfidence: Float,
    val validationGatesPassed: Boolean,
    val endpointPatterns: Int,
    val observedFormats: String,
    val adapterVersion: Long,
    val reconciledRounds: Long,
    val persistenceHealthy: Boolean,
    val persistenceMessage: String,
    val persistedAdapters: Int,
    val mappedFields: Int,
    val schemaPaths: Int,
    val lastRevisionReason: String,
    val financialAnalysisSuspended: Boolean,
    val suppressedFinancialEvents: Long,
    val schemaDrifts: Int
) {
    fun signedLimitations(): Set<String> = buildSet {
        val normalizedStatus = status.lowercase(Locale.US).replace(Regex("[^a-z0-9_]+"), "_").take(40)
        if (normalizedStatus.isNotBlank() && normalizedStatus != "validated") {
            add("provider_adapter_status_$normalizedStatus")
        }
        if (!validationGatesPassed) add("provider_validation_gates_pending")
        if (!persistenceHealthy) add("provider_adapter_persistence_degraded")
        if (mappedFields == 0) add("provider_semantic_mapping_unavailable")
        if (financialAnalysisSuspended) add("provider_financial_analysis_suspended")
        if (schemaDrifts > 0) add("provider_schema_drift_observed")
    }

    fun signedExplanationSuffix(): String = buildString {
        append("providerAdapter=")
        append(status.take(40))
        append("; adapterRevision=")
        append(adapterVersion.coerceAtLeast(0L))
        append("; validationGates=")
        append(if (validationGatesPassed) "passed" else "pending")
        append("; estimatedConfidence=")
        append(String.format(Locale.US, "%.2f", estimatedConfidence.coerceIn(0f, 1f)))
        append("; financialInterpretation=")
        append(if (financialAnalysisSuspended) "suspended" else "enabled")
        append("; persistence=")
        append(if (persistenceHealthy) "healthy" else "degraded")
    }.take(MAX_SIGNED_EXPLANATION_CHARS)

    fun asText(): String = buildString {
        appendLine("AdapterId=${adapterId.ifBlank { "none" }}")
        appendLine("Status=$status")
        appendLine("EstimatedConfidence=${String.format(Locale.US, "%.2f", estimatedConfidence.coerceIn(0f, 1f))}")
        appendLine("ValidationGatesPassed=$validationGatesPassed")
        appendLine("EndpointPatterns=${endpointPatterns.coerceAtLeast(0)}")
        appendLine("ObservedFormats=${observedFormats.ifBlank { "none" }}")
        appendLine("AdapterVersion=${adapterVersion.coerceAtLeast(0L)}")
        appendLine("ReconciledRounds=${reconciledRounds.coerceAtLeast(0L)}")
        appendLine("MappedFields=${mappedFields.coerceAtLeast(0)}")
        appendLine("SchemaPaths=${schemaPaths.coerceAtLeast(0)}")
        appendLine("LastRevisionReason=${lastRevisionReason.ifBlank { "none" }}")
        appendLine("PersistenceHealthy=$persistenceHealthy")
        appendLine("PersistenceMessage=${persistenceMessage.ifBlank { "none" }}")
        appendLine("PersistedAdapters=${persistedAdapters.coerceAtLeast(0)}")
        appendLine("FinancialAnalysisSuspended=$financialAnalysisSuspended")
        appendLine("SuppressedFinancialEvents=${suppressedFinancialEvents.coerceAtLeast(0L)}")
        appendLine("SchemaDrifts=${schemaDrifts.coerceAtLeast(0)}")
        appendLine("SignedLimitations=${signedLimitations().sorted().joinToString(",").ifBlank { "none" }}")
    }.take(MAX_DIAGNOSTIC_CHARS)

    companion object {
        private const val MAX_SIGNED_EXPLANATION_CHARS = 320
        private const val MAX_DIAGNOSTIC_CHARS = 4_096
    }
}

object ProviderAdaptiveExport {
    fun from(state: ShieldState): ProviderAdaptiveExportSummary = ProviderAdaptiveExportSummary(
        adapterId = sanitize(state.providerAdapterId, 64),
        status = sanitize(state.providerAdapterStatus, 40).ifBlank { "NEW" },
        estimatedConfidence = state.providerAdapterConfidence.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 0f,
        validationGatesPassed = state.providerValidationGatesPassed,
        endpointPatterns = state.providerEndpointPatterns.coerceAtLeast(0),
        observedFormats = sanitize(state.providerObservedFormats, 160),
        adapterVersion = state.providerAdapterVersion.coerceAtLeast(0L),
        reconciledRounds = state.providerReconciledRounds.coerceAtLeast(0L),
        persistenceHealthy = state.providerPersistenceHealthy,
        persistenceMessage = sanitize(state.providerPersistenceMessage, 160),
        persistedAdapters = state.providerPersistedAdapters.coerceAtLeast(0),
        mappedFields = state.providerMappedFields.coerceAtLeast(0),
        schemaPaths = state.providerSchemaPaths.coerceAtLeast(0),
        lastRevisionReason = sanitize(state.providerLastRevisionReason, 160),
        financialAnalysisSuspended = state.providerFinancialAnalysisSuspended,
        suppressedFinancialEvents = state.providerSuppressedFinancialEvents.coerceAtLeast(0L),
        schemaDrifts = state.configDrifts.coerceAtLeast(0)
    )

    private fun sanitize(value: String, maxChars: Int): String = value
        .replace(Regex("[\\r\\n\\t]+"), " ")
        .replace(Regex("(?i)(token|password|authorization|cookie|secret)\\s*[:=]\\s*[^ ,;]+"), "$1=[redacted]")
        .trim()
        .take(maxChars)
}
