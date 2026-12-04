package com.gaurishankar.pantheon.proofshield.evasion

import kotlin.math.abs
import kotlin.math.sqrt

data class OutcomeState(val gameVersion: String, val mode: String, val reelSet: String, val betClass: String)
data class DistributionAssessment(val sufficient: Boolean, val incompatible: Boolean, val samples: Int, val totalVariation: Double, val maxZ: Double, val explanation: String)

class StateConditionedDistributionModel(private val maxStates: Int = 64) {
    private val states = linkedMapOf<OutcomeState, MutableMap<String, Long>>()

    @Synchronized fun observe(state: OutcomeState, symbols: Iterable<String>) {
        val counts = states.getOrPut(state.sanitized()) { linkedMapOf() }
        symbols.take(256).forEach { symbol -> counts[symbol.take(80)] = (counts[symbol.take(80)] ?: 0L) + 1L }
        touch(state.sanitized())
    }

    @Synchronized fun assessment(
        state: OutcomeState,
        expected: Map<String, Double>,
        minimumSamples: Int = 100,
        totalVariationThreshold: Double = 0.15,
        zThreshold: Double = 4.0
    ): DistributionAssessment {
        val counts = states[state.sanitized()].orEmpty()
        val samples = counts.values.sum().toInt()
        if (samples < minimumSamples) return DistributionAssessment(false, false, samples, 0.0, 0.0, "Insufficient samples for this exact game state")
        val symbols = counts.keys + expected.keys
        var tv = 0.0
        var maxZ = 0.0
        symbols.forEach { symbol ->
            val observedP = (counts[symbol] ?: 0L).toDouble() / samples
            val expectedP = (expected[symbol] ?: 0.0).coerceIn(0.0, 1.0)
            tv += abs(observedP - expectedP)
            val variance = samples * expectedP * (1.0 - expectedP)
            val z = if (variance <= 1e-12) if (abs(observedP - expectedP) <= 1e-12) 0.0 else Double.POSITIVE_INFINITY
            else abs((counts[symbol] ?: 0L) - samples * expectedP) / sqrt(variance)
            if (z > maxZ) maxZ = z
        }
        tv *= 0.5
        val incompatible = tv >= totalVariationThreshold && maxZ >= zThreshold
        return DistributionAssessment(true, incompatible, samples, tv, maxZ,
            if (incompatible) "Observed conditional distribution conflicts with expected model" else "No incompatibility detected for this state")
    }

    @Synchronized fun sampleCount(state: OutcomeState): Long = states[state.sanitized()]?.values?.sum() ?: 0L

    private fun OutcomeState.sanitized() = OutcomeState(gameVersion.take(80), mode.take(80), reelSet.take(80), betClass.take(80))
    private fun touch(key: OutcomeState) {
        val value = states.remove(key) ?: return
        states[key] = value
        while (states.size > maxStates) states.remove(states.keys.first())
    }
}
