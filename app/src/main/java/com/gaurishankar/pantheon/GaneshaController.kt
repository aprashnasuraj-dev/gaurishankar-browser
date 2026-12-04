package com.gaurishankar.pantheon

import java.util.EnumMap
import java.util.LinkedHashMap
import kotlin.math.abs

enum class RequestCategory { SPIN, CONFIG, HEARTBEAT }

sealed interface GaneshaFinding {
    data class Observing(val samples: Int, val ewmaMs: Double) : GaneshaFinding
    data class Normal(val samples: Int, val medianMs: Double, val madMs: Double, val ewmaMs: Double) : GaneshaFinding
    data class Anomaly(
        val durationMs: Long,
        val medianMs: Double,
        val madMs: Double,
        val ewmaMs: Double,
        val consecutive: Int
    ) : GaneshaFinding
}

/** Fixed 50-sample EWMA + median/MAD analyzer. It observes timing and never delays traffic. */
class RobustTimingAnalyzer(
    private val capacity: Int = 50,
    private val alpha: Double = 0.20
) {
    private val raw = LongArray(capacity)
    private var count = 0
    private var next = 0
    private var ewmaMs = 0.0
    private var consecutiveAnomalies = 0

    fun observe(durationMs: Long): GaneshaFinding {
        require(durationMs >= 0L) { "duration must be non-negative" }
        val baselineCount = count
        val baselineMedian = median()
        val baselineMad = mad(baselineMedian)
        val effectiveMad = baselineMad.coerceAtLeast(1.0)
        val threshold = baselineMedian + 3.0 * effectiveMad
        val anomalous = baselineCount >= MIN_BASELINE_SAMPLES &&
            durationMs.toDouble().isFinite() && threshold.isFinite() &&
            durationMs.toDouble() > threshold

        consecutiveAnomalies = if (anomalous) consecutiveAnomalies + 1 else 0
        ewmaMs = if (baselineCount == 0) durationMs.toDouble() else {
            (alpha * durationMs + (1.0 - alpha) * ewmaMs)
                .takeIf(Double::isFinite) ?: durationMs.toDouble()
        }
        addRaw(durationMs)

        return when {
            baselineCount < MIN_BASELINE_SAMPLES -> GaneshaFinding.Observing(count, ewmaMs)
            anomalous -> GaneshaFinding.Anomaly(
                durationMs = durationMs,
                medianMs = baselineMedian,
                madMs = baselineMad,
                ewmaMs = ewmaMs,
                consecutive = consecutiveAnomalies
            )
            else -> GaneshaFinding.Normal(count, baselineMedian, baselineMad, ewmaMs)
        }
    }

    fun reset() {
        raw.fill(0L)
        count = 0
        next = 0
        ewmaMs = 0.0
        consecutiveAnomalies = 0
    }

    fun sampleCount(): Int = count
    fun ewma(): Double = ewmaMs
    fun consecutiveAnomalyCount(): Int = consecutiveAnomalies

    fun rawSamples(): LongArray {
        if (count == 0) return LongArray(0)
        val result = LongArray(count)
        val start = if (count < capacity) 0 else next
        for (offset in 0 until count) result[offset] = raw[(start + offset) % capacity]
        return result
    }

    fun median(): Double {
        val values = rawSamples()
        if (values.isEmpty()) return 0.0
        values.sort()
        val middle = values.size / 2
        return if (values.size % 2 == 0) {
            (values[middle - 1].toDouble() + values[middle].toDouble()) / 2.0
        } else values[middle].toDouble()
    }

    fun mad(median: Double = median()): Double {
        val values = rawSamples()
        if (values.isEmpty()) return 0.0
        val deviations = DoubleArray(values.size) { abs(values[it].toDouble() - median) }
        deviations.sort()
        val middle = deviations.size / 2
        return if (deviations.size % 2 == 0) {
            (deviations[middle - 1] + deviations[middle]) / 2.0
        } else deviations[middle]
    }

    private fun addRaw(value: Long) {
        raw[next] = value
        next = (next + 1) % capacity
        if (count < capacity) count++
    }

    companion object {
        private const val MIN_BASELINE_SAMPLES = 8
    }
}

class GaneshaController(
    private val stateStore: ShieldStateStore,
    errorSink: (ModuleId, Throwable) -> Unit
) : ShieldModule(ModuleId.GANESHA, errorSink) {
    private data class Pending(val startedAtMs: Long, val category: RequestCategory)

    private val pending = object : LinkedHashMap<String, Pending>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pending>?): Boolean = size > 64
    }
    private val recentlyCompleted = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 64
    }
    private val analyzers = EnumMap<RequestCategory, RobustTimingAnalyzer>(RequestCategory::class.java).apply {
        RequestCategory.entries.forEach { put(it, RobustTimingAnalyzer()) }
    }
    private var criticalLatched = false

    fun onRequest(event: ShieldEvent) = protect {
        expireStale(event.timestampMs)
        val key = event.requestId.ifBlank { event.roundId }
        if (key.isBlank()) return@protect
        pending[key] = Pending(
            startedAtMs = event.timestampMs.coerceAtLeast(0L),
            category = classify(event.url, event.category)
        )
        if (!criticalLatched) stateStore.setModule(ModuleId.GANESHA, ModuleHealth.ACTIVE)
    }

    fun onResponse(event: ShieldEvent): GaneshaFinding? = protect {
        val key = event.requestId.ifBlank { event.roundId }
        if (key.isNotBlank() && recentlyCompleted.containsKey(key)) return@protect null
        val matched = pending.remove(key)
        if (key.isNotBlank()) recentlyCompleted[key] = event.timestampMs
        val category = matched?.category ?: classify(event.url, event.category)
        val duration = when {
            event.durationMs >= 0L -> event.durationMs
            matched != null && event.timestampMs >= matched.startedAtMs -> event.timestampMs - matched.startedAtMs
            else -> return@protect null
        }
        val finding = analyzers.getValue(category).observe(duration)
        when (finding) {
            is GaneshaFinding.Observing, is GaneshaFinding.Normal -> {
                if (!criticalLatched) stateStore.setModule(ModuleId.GANESHA, ModuleHealth.ACTIVE)
            }
            is GaneshaFinding.Anomaly -> {
                val critical = finding.consecutive >= 2
                if (critical) criticalLatched = true
                stateStore.latencyAnomaly(
                    "Latency anomaly: ${finding.durationMs} ms exceeded median ${finding.medianMs.toInt()} + 3×MAD ${finding.madMs.toInt()} ms.",
                    critical = critical
                )
            }
        }
        finding
    }

    fun resetForJourney() {
        pending.clear()
        recentlyCompleted.clear()
        analyzers.values.forEach(RobustTimingAnalyzer::reset)
        criticalLatched = false
        resetBreaker()
    }

    fun pendingCount(): Int = pending.size
    fun analyzer(category: RequestCategory): RobustTimingAnalyzer = analyzers.getValue(category)

    override fun onBypassed() {
        stateStore.setModule(ModuleId.GANESHA, ModuleHealth.WARNING)
    }

    private fun expireStale(nowMs: Long) {
        val cutoff = nowMs - 300_000L
        val iterator = pending.entries.iterator()
        while (iterator.hasNext()) if (iterator.next().value.startedAtMs < cutoff) iterator.remove()
    }

    private fun classify(url: String, categoryHint: String): RequestCategory {
        val value = (categoryHint + " " + url).lowercase()
        return when {
            listOf("heartbeat", "keepalive", "ping", "health").any(value::contains) -> RequestCategory.HEARTBEAT
            listOf("config", "manifest", "paytable", "bootstrap").any(value::contains) -> RequestCategory.CONFIG
            else -> RequestCategory.SPIN
        }
    }
}
