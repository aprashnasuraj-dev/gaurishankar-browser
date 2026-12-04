package com.gaurishankar.pantheon.proofshield.evasion

import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

data class DriftSignal(val direction: String, val zScore: Double, val relativeShift: Double, val sampleCount: Int, val consecutiveBreaches: Int)

class SequentialDriftDetector(
    private val referenceWindow: Int = 80,
    private val recentWindow: Int = 20,
    private val zThreshold: Double = 4.0,
    private val minimumRelativeShift: Double = 0.05,
    private val requiredConsecutiveBreaches: Int = 3
) {
    private val values = ArrayDeque<Double>(referenceWindow + recentWindow)
    private var breaches = 0

    @Synchronized
    fun observe(value: Double): DriftSignal? {
        if (!value.isFinite()) return null
        values.addLast(value)
        while (values.size > referenceWindow + recentWindow) values.removeFirst()
        if (values.size < referenceWindow + recentWindow) return null
        val list = values.toList()
        val reference = list.take(referenceWindow)
        val recent = list.takeLast(recentWindow)
        val refMean = reference.average()
        val recentMean = recent.average()
        val refVariance = variance(reference, refMean)
        val recentVariance = variance(recent, recentMean)
        val standardError = sqrt(refVariance / reference.size + recentVariance / recent.size)
        val difference = recentMean - refMean
        val z = if (standardError <= 1e-12) if (abs(difference) <= 1e-12) 0.0 else Double.POSITIVE_INFINITY else abs(difference) / standardError
        val relative = abs(difference) / max(abs(refMean), 1e-9)
        if (z >= zThreshold && relative >= minimumRelativeShift) breaches++ else breaches = 0
        if (breaches < requiredConsecutiveBreaches) return null
        return DriftSignal(if (difference > 0) "UP" else "DOWN", z, relative, values.size, breaches)
    }

    @Synchronized
    fun reset() {
        values.clear()
        breaches = 0
    }
    private fun variance(values: List<Double>, mean: Double): Double = if (values.size < 2) 0.0 else values.sumOf { (it - mean) * (it - mean) } / (values.size - 1)
}
