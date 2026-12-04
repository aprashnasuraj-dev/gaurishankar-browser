package com.gaurishankar.pantheon.proofshield.adaptive

import kotlin.math.min

/** Deterministic, explainable confidence. No arbitrary per-event confidence increments. */
object ProviderConfidenceModel {
    private const val ENDPOINT_WEIGHT = 0.10
    private const val FIELD_WEIGHT = 0.15
    private const val CORRELATION_WEIGHT = 0.20
    private const val ROUND_WEIGHT = 0.25
    private const val RECONCILIATION_WEIGHT = 0.20
    private const val SCHEMA_WEIGHT = 0.10

    fun calculate(value: AdapterEvidenceMetrics): AdapterConfidence {
        val metrics = value.bounded()
        val endpoint = saturate(metrics.repeatedEndpointObservations, 20)
        val fields = saturate(metrics.stableFieldObservations, 20)
        val correlation = saturate(metrics.requestResponseCorrelations, 20)
        val rounds = saturate(metrics.completeRounds, 20)
        val reconciliation = if (metrics.completeRounds == 0L) 0.0 else {
            (metrics.reconciledRounds.toDouble() / metrics.completeRounds.toDouble()).coerceIn(0.0, 1.0)
        }
        val schema = saturate(metrics.stableSchemaObservations, 10)
        val penalty = min(0.90, metrics.contradictions * 0.10 + metrics.criticalSchemaDrifts * 0.20)
        val weighted = endpoint * ENDPOINT_WEIGHT +
            fields * FIELD_WEIGHT +
            correlation * CORRELATION_WEIGHT +
            rounds * ROUND_WEIGHT +
            reconciliation * RECONCILIATION_WEIGHT +
            schema * SCHEMA_WEIGHT
        val mandatory = metrics.completeRounds >= 3L &&
            metrics.reconciledRounds >= 3L &&
            correlation >= 0.60 &&
            fields >= 0.60 &&
            rounds >= 0.15 &&
            reconciliation >= 0.75 &&
            metrics.contradictions == 0L &&
            metrics.criticalSchemaDrifts == 0L
        return AdapterConfidence(
            endpointRecurrence = endpoint,
            stableSemanticFields = fields,
            requestResponseCorrelation = correlation,
            roundReconstruction = rounds,
            balanceReconciliation = reconciliation,
            schemaStability = schema,
            contradictionPenalty = penalty,
            overall = (weighted - penalty).coerceIn(0.0, 1.0),
            mandatoryValidationGatesPassed = mandatory
        )
    }

    fun status(value: AdapterEvidenceMetrics, confidence: AdapterConfidence = calculate(value)): ProviderAdapterStatus {
        val metrics = value.bounded()
        return when {
            metrics.criticalSchemaDrifts > 0L -> ProviderAdapterStatus.DRIFT_DETECTED
            metrics.contradictions > 0L -> ProviderAdapterStatus.DEGRADED
            metrics.unsupportedObservations >= 3L && metrics.stableFieldObservations == 0L && metrics.completeRounds == 0L -> ProviderAdapterStatus.UNSUPPORTED
            confidence.mandatoryValidationGatesPassed && confidence.overall >= 0.75 -> ProviderAdapterStatus.VALIDATED
            metrics.completeRounds > 0L -> ProviderAdapterStatus.ROUND_CANDIDATE
            metrics.stableFieldObservations > 0L || metrics.requestResponseCorrelations > 0L -> ProviderAdapterStatus.LEARNING
            metrics.endpointObservations > 0L -> ProviderAdapterStatus.OBSERVING
            else -> ProviderAdapterStatus.NEW
        }
    }

    private fun saturate(value: Long, target: Int): Double =
        (value.coerceAtLeast(0L).toDouble() / target.toDouble()).coerceIn(0.0, 1.0)
}
