package com.gaurishankar.pantheon.proofshield.evasion

import kotlin.math.ln

data class PredictiveLeakagePlan(
    val planId: String,
    val modelHash: String,
    val featureSetHash: String,
    val baselineProbability: Double,
    val evaluationStartRound: Long,
    val evaluationEndRound: Long,
    val registeredAtMs: Long,
    val minimumSamples: Int = 200,
    val minimumBrierLift: Double = 0.02
)

data class PredictiveLeakageAssessment(val sufficient: Boolean, val predictiveLeakage: Boolean, val samples: Int, val modelBrier: Double, val baselineBrier: Double, val lift: Double)

class PredictiveLeakageRegistry {
    private val plans = linkedMapOf<String, PlanState>()

    @Synchronized fun register(plan: PredictiveLeakagePlan) {
        require(plan.planId.isNotBlank() && plan.modelHash.isNotBlank() && plan.featureSetHash.isNotBlank())
        require(plan.baselineProbability in 0.0..1.0)
        require(plan.evaluationStartRound <= plan.evaluationEndRound)
        require(plan.planId !in plans) { "plan already registered" }
        plans[plan.planId] = PlanState(plan)
    }

    @Synchronized fun recordPrediction(planId: String, roundIndex: Long, probability: Double, predictionTimestampMs: Long, commitmentTimestampMs: Long): Boolean {
        val state = plans[planId] ?: return false
        if (roundIndex !in state.plan.evaluationStartRound..state.plan.evaluationEndRound) return false
        if (predictionTimestampMs < state.plan.registeredAtMs || predictionTimestampMs >= commitmentTimestampMs) return false
        if (probability !in 0.0..1.0 || roundIndex in state.predictions) return false
        state.predictions[roundIndex] = Prediction(probability, commitmentTimestampMs)
        return true
    }

    @Synchronized fun recordOutcome(planId: String, roundIndex: Long, outcome: Boolean, outcomeTimestampMs: Long): Boolean {
        val state = plans[planId] ?: return false
        val prediction = state.predictions[roundIndex] ?: return false
        if (outcomeTimestampMs <= prediction.commitmentTimestampMs || roundIndex in state.outcomes) return false
        state.outcomes[roundIndex] = outcome
        return true
    }

    @Synchronized fun assess(planId: String): PredictiveLeakageAssessment {
        val state = plans[planId] ?: error("unknown plan")
        val matched = state.outcomes.entries.mapNotNull { (round, outcome) -> state.predictions[round]?.let { it.probability to outcome } }
        if (matched.isEmpty()) return PredictiveLeakageAssessment(false, false, 0, Double.NaN, Double.NaN, Double.NaN)
        val model = matched.sumOf { (p, outcome) -> val y = if (outcome) 1.0 else 0.0; (p - y) * (p - y) } / matched.size
        val baseP = state.plan.baselineProbability
        val baseline = matched.sumOf { (_, outcome) -> val y = if (outcome) 1.0 else 0.0; (baseP - y) * (baseP - y) } / matched.size
        val lift = baseline - model
        val sufficient = matched.size >= state.plan.minimumSamples
        return PredictiveLeakageAssessment(sufficient, sufficient && lift >= state.plan.minimumBrierLift, matched.size, model, baseline, lift)
    }

    private data class Prediction(val probability: Double, val commitmentTimestampMs: Long)
    private data class PlanState(val plan: PredictiveLeakagePlan, val predictions: MutableMap<Long, Prediction> = linkedMapOf(), val outcomes: MutableMap<Long, Boolean> = linkedMapOf())
}
