package com.gaurishankar.pantheon.proofshield.evasion

import com.gaurishankar.pantheon.ShieldEvent
import com.gaurishankar.pantheon.proofshield.CanonicalEvidence
import com.gaurishankar.pantheon.proofshield.CaptureLayer
import com.gaurishankar.pantheon.proofshield.CoverageState
import com.gaurishankar.pantheon.proofshield.ShieldId
import java.util.ArrayDeque
import java.util.LinkedHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round
import kotlin.math.sqrt

internal fun isNearQuantizationBoundary(value: Double): Boolean {
    if (!value.isFinite() || value < 0.0) return false
    val roundedMs = round(value).toLong()
    return (roundedMs % 50L) in 0L..1L || (roundedMs % 100L) in 0L..1L
}

enum class FusionSeverity { OBSERVATION, WARNING, CRITICAL }

data class FusionFinding(
    val shield: ShieldId,
    val severity: FusionSeverity,
    val code: String,
    val explanation: String,
    val corroboration: Set<String>,
    val fingerprint: String
)

/**
 * Bounded, allocation-conscious fusion layer for operator-evasion observations.
 * It runs only on ShieldDispatchers.analysis and never alters, delays or blocks provider traffic.
 */
class EvasionFusionEngine(
    private val timing: TimingManipulationDetector = TimingManipulationDetector(),
    private val syntheticRtp: SyntheticRtpDetector = SyntheticRtpDetector(),
    private val settlement: DelayedSettlementTracker = DelayedSettlementTracker(),
    private val consensus: CrossLayerConsensus = CrossLayerConsensus(),
    private val dedupeCapacity: Int = 96
) {
    private val emitted = object : LinkedHashMap<String, Long>(dedupeCapacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > dedupeCapacity
    }

    @Synchronized
    fun observe(event: ShieldEvent, evidence: CanonicalEvidence): List<FusionFinding> {
        val now = evidence.timestampMs.coerceAtLeast(0L)
        val candidates = buildList {
            timing.observe(event, evidence)?.let(::add)
            syntheticRtp.observe(event, evidence)?.let(::add)
            settlement.observe(event, evidence).let(::addAll)
            consensus.observe(event, evidence)?.let(::add)
        }
        return candidates.filter { finding ->
            val previous = emitted[finding.fingerprint]
            val cooldown = if (finding.severity == FusionSeverity.CRITICAL) 10_000L else 30_000L
            if (previous != null && now - previous in 0 until cooldown) false
            else { emitted[finding.fingerprint] = now; true }
        }
    }

    @Synchronized fun reset() {
        timing.reset(); syntheticRtp.reset(); settlement.reset(); consensus.reset(); emitted.clear()
    }

    fun estimatedStateBytes(): Int = timing.estimatedStateBytes() + syntheticRtp.estimatedStateBytes() +
        settlement.estimatedStateBytes() + consensus.estimatedStateBytes() + dedupeCapacity * 96
}

class TimingManipulationDetector(
    private val maxSeries: Int = 8,
    private val maxSamples: Int = 96,
    private val minimumSamples: Int = 24
) {
    private val series = linkedMapOf<String, TimingSeries>()
    private var lastTimestampMs = -1L
    private var timestampRegressions = 0

    @Synchronized
    fun observe(event: ShieldEvent, evidence: CanonicalEvidence): FusionFinding? {
        val duration = event.durationMs
        if (evidence.timestampMs < lastTimestampMs - 250L) timestampRegressions++
        if (evidence.timestampMs > lastTimestampMs) lastTimestampMs = evidence.timestampMs
        if (duration !in 0..300_000) return if (timestampRegressions >= 2) timestampFinding() else null

        val key = (event.category.ifBlank { event.type } + "|" + hostClass(event.url)).take(96)
        val state = series.getOrPut(key) { TimingSeries(SequentialDriftDetector(64, 16, 4.5, 0.08, 3)) }
        state.values.addLast(duration.toDouble())
        while (state.values.size > maxSamples) state.values.removeFirst()
        state.drift.observe(duration.toDouble())?.let { state.driftBreaches++ }
        touch(key)
        if (state.values.size < minimumSamples) return if (timestampRegressions >= 2) timestampFinding() else null

        val values = state.values.toList()
        val quantized = values.count(::isNearQuantizationBoundary).toDouble() / values.size
        val repeats = values.zipWithNext().count { (a, b) -> abs(a - b) <= 1.0 }.toDouble() / max(1, values.size - 1)
        val alternating = if (values.size < 8) 0.0 else {
            val differences = values.zipWithNext { a, b -> b - a }
            differences.zipWithNext().count { (a, b) -> a * b < 0 && abs(abs(a) - abs(b)) <= 2.0 }.toDouble() / max(1, differences.size - 1)
        }
        val signals = linkedSetOf<String>()
        if (quantized >= 0.80) signals += "coarse_latency_quantization"
        if (repeats >= 0.65) signals += "near_identical_latency_repetition"
        if (alternating >= 0.55) signals += "alternating_delay_pattern"
        if (state.driftBreaches >= 2) signals += "persistent_distribution_shift"
        if (timestampRegressions >= 2) signals += "capture_clock_regression"
        if (signals.size < 2) return null
        return FusionFinding(
            ShieldId.GANESHA,
            if (signals.size >= 3) FusionSeverity.WARNING else FusionSeverity.OBSERVATION,
            "timing_manipulation_pattern",
            "Repeated timing structure is incompatible with ordinary jitter; this is an observation, not attribution.",
            signals,
            "timing|$key|${signals.sorted().joinToString(",")}".take(220)
        )
    }

    @Synchronized
    fun reset() {
        series.values.forEach { state ->
            state.drift.reset()
            state.values.clear()
            state.driftBreaches = 0
        }
        series.clear()
        lastTimestampMs = -1L
        timestampRegressions = 0
    }
    fun estimatedStateBytes(): Int = maxSeries * maxSamples * 16 + 4096

    private fun timestampFinding() = FusionFinding(
        ShieldId.GANESHA, FusionSeverity.OBSERVATION, "capture_clock_regression",
        "Multiple capture timestamps moved backwards; timing evidence is being treated cautiously.",
        setOf("capture_clock_regression", "monotonicity_guard"), "timing|clock-regression"
    )

    private fun touch(key: String) {
        val value = series.remove(key) ?: return
        series[key] = value
        while (series.size > maxSeries) series.remove(series.keys.first())
    }

    private fun hostClass(url: String): String = runCatching { java.net.URI(url.take(2048)).host.orEmpty().lowercase() }.getOrDefault("").take(80)
    private data class TimingSeries(val drift: SequentialDriftDetector, val values: ArrayDeque<Double> = ArrayDeque(), var driftBreaches: Int = 0)
}

class SyntheticRtpDetector(private val capacity: Int = 128) {
    private companion object {
        const val BLOCK_SIZE = 20
        const val MIN_PARTIAL_BLOCK_SAMPLES = 12
        const val MAX_BLOCK_HISTORY = 8
    }

    private val ratios = ArrayDeque<Double>(capacity)
    private val blockSums = ArrayDeque<Long>(MAX_BLOCK_HISTORY)
    private var blockCount = 0
    private var blockScaledSum = 0L

    @Synchronized
    fun observe(event: ShieldEvent, evidence: CanonicalEvidence): FusionFinding? {
        if (event.type != "spin_observation" || !event.valid) return null
        val bet = event.bet ?: return null
        val win = event.win ?: return null
        if (!bet.isFinite() || !win.isFinite() || bet <= 0.0 || win < 0.0) return null
        val ratio = (win / bet).coerceAtMost(1_000_000.0)
        ratios.addLast(ratio)
        while (ratios.size > capacity) ratios.removeFirst()
        blockScaledSum += round(ratio * 10_000.0).toLong()
        blockCount++
        if (blockCount == BLOCK_SIZE) commitCompleteBlock()

        val effectiveBlocks = blockSums.toMutableList()
        val partialBlock = normalizedPartialBlock()
        if (partialBlock != null) effectiveBlocks += partialBlock
        if (ratios.size < 80 || effectiveBlocks.size < 4) return null

        val list = ratios.toList()
        val unique = list.map { round(it * 1000.0).toLong() }.toSet().size
        val duplicateRatio = 1.0 - unique.toDouble() / list.size
        val repetitionWindow = effectiveBlocks.takeLast(5)
        val convergenceWindow = effectiveBlocks.takeLast(4)
        val identicalBlocks = repetitionWindow.groupingBy { it }.eachCount().values.maxOrNull() ?: 1
        val mean = list.average()
        val variance = list.sumOf { (it - mean) * (it - mean) } / max(1, list.size - 1)
        val zeroRate = list.count { it == 0.0 }.toDouble() / list.size
        val signals = linkedSetOf<String>()
        if (duplicateRatio >= 0.90 && unique <= 8) signals += "low_payout_diversity"
        if (identicalBlocks >= 3) {
            signals += if (partialBlock != null && repetitionWindow.count { it == partialBlock } >= 3) {
                "repeating_normalized_partial_payout_sum"
            } else {
                "repeating_20_round_payout_sum"
            }
        }
        if (variance <= 1e-6 && list.any { it > 0.0 }) signals += "near_zero_payout_variance"
        if (zeroRate in 0.05..0.95 && convergenceWindow.maxOrNull() == convergenceWindow.minOrNull()) {
            signals += if (partialBlock != null) "normalized_partial_rtp_convergence" else "fixed_window_rtp_convergence"
        }
        if (signals.size < 2) return null
        return FusionFinding(
            ShieldId.ARJUNA,
            if (signals.size >= 3) FusionSeverity.WARNING else FusionSeverity.OBSERVATION,
            "synthetic_rtp_pattern",
            "Outcome aggregates show unusually repeated structure. Partial windows are normalized and treated as provisional; more independent rounds are required before stronger conclusions.",
            signals,
            "synthetic-rtp|${evidence.journeyId}|${signals.sorted().joinToString(",")}".take(220)
        )
    }

    @Synchronized
    fun reset() {
        ratios.clear()
        blockSums.clear()
        blockCount = 0
        blockScaledSum = 0L
    }

    fun estimatedStateBytes(): Int = capacity * 16 + 4096

    private fun commitCompleteBlock() {
        blockSums.addLast(blockScaledSum)
        while (blockSums.size > MAX_BLOCK_HISTORY) blockSums.removeFirst()
        blockCount = 0
        blockScaledSum = 0L
    }

    /**
     * A partial block is never promoted to durable history. Once it has enough samples to be
     * statistically meaningful, it is normalized to a 20-spin equivalent and included only in
     * the current comparison. This prevents a 19-spin session ending from silently losing its
     * aggregate while avoiding over-weighting very short partial windows.
     */
    private fun normalizedPartialBlock(): Long? {
        if (blockCount !in MIN_PARTIAL_BLOCK_SAMPLES until BLOCK_SIZE) return null
        return round(blockScaledSum.toDouble() * BLOCK_SIZE.toDouble() / blockCount.toDouble()).toLong()
    }
}

class DelayedSettlementTracker(private val capacity: Int = 64) {
    private val rounds = object : LinkedHashMap<String, RoundState>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RoundState>?): Boolean = size > capacity
    }
    private val completedDelays = ArrayDeque<Long>(32)
    private var consecutiveLate = 0

    @Synchronized
    fun observe(event: ShieldEvent, evidence: CanonicalEvidence): List<FusionFinding> {
        val output = mutableListOf<FusionFinding>()
        val roundId = evidence.roundId.take(160)
        if (roundId.isNotBlank()) {
            val state = rounds.getOrPut(roundId) { RoundState() }
            when (event.type) {
                "round_commitment", "web_request_start" -> if (state.startedAtMs < 0) state.startedAtMs = evidence.timestampMs
                "spin_observation", "round_reveal" -> {
                    state.outcomeAtMs = max(state.outcomeAtMs, evidence.timestampMs)
                    event.win?.let { state.observedWin = it }
                }
                "round_settlement", "balance_update" -> {
                    val previousHash = state.settlementHash
                    if (previousHash.isNotBlank() && evidence.payloadHash.isNotBlank() && previousHash != evidence.payloadHash) {
                        output += finding(roundId, FusionSeverity.CRITICAL, "conflicting_settlement_payload", setOf("duplicate_settlement", "payload_hash_conflict"))
                    }
                    if (evidence.payloadHash.isNotBlank()) state.settlementHash = evidence.payloadHash
                    if (state.settledAtMs >= 0 && evidence.timestampMs != state.settledAtMs) state.duplicateSettlements++
                    state.settledAtMs = max(state.settledAtMs, evidence.timestampMs)
                    event.win?.let { settled ->
                        val observed = state.observedWin
                        if (observed != null && abs(observed - settled) > 0.01) {
                            output += finding(roundId, FusionSeverity.CRITICAL, "settlement_value_conflict", setOf("outcome_settlement_mismatch", "same_round_correlation"))
                        }
                    }
                    val anchor = max(state.startedAtMs, state.outcomeAtMs)
                    if (anchor >= 0) {
                        val delay = (evidence.timestampMs - anchor).coerceAtLeast(0L)
                        val late = isLate(delay)
                        if (late) consecutiveLate++ else consecutiveLate = 0
                        completedDelays.addLast(delay)
                        while (completedDelays.size > 32) completedDelays.removeFirst()
                        if (consecutiveLate >= 2) output += finding(roundId, FusionSeverity.WARNING, "persistent_delayed_settlement", setOf("robust_delay_outlier", "consecutive_late_settlement"))
                    }
                }
            }
        }
        val now = evidence.timestampMs
        rounds.entries.take(8).forEach { (id, state) ->
            if (!state.missingReported && state.outcomeAtMs >= 0 && state.settledAtMs < 0 && now - state.outcomeAtMs > 15_000L) {
                state.missingReported = true
                output += finding(id, FusionSeverity.OBSERVATION, "settlement_not_observed", setOf("outcome_seen", "settlement_timeout"))
            }
        }
        return output
    }

    @Synchronized fun reset() { rounds.clear(); completedDelays.clear(); consecutiveLate = 0 }
    fun estimatedStateBytes(): Int = capacity * 320 + 4096

    private fun isLate(delay: Long): Boolean {
        if (completedDelays.size < 12) return delay > 15_000L
        val sorted = completedDelays.sorted()
        val median = sorted[sorted.size / 2]
        val deviations = sorted.map { abs(it - median) }.sorted()
        val mad = deviations[deviations.size / 2]
        return delay > max(3_000L, median + 6L * max(1L, mad))
    }

    private fun finding(roundId: String, severity: FusionSeverity, code: String, signals: Set<String>) = FusionFinding(
        ShieldId.LAKSHMI, severity, code,
        when (code) {
            "conflicting_settlement_payload" -> "Two settlement observations for the same round were incompatible; pause and preserve the evidence bundle."
            "settlement_value_conflict" -> "The observed outcome and settlement value for the same round did not agree."
            "persistent_delayed_settlement" -> "Settlement completion was repeatedly delayed beyond the journey's robust baseline."
            else -> "An outcome was observed without a corresponding settlement inside the observation window."
        }, signals, "settlement|$code|$roundId"
    )

    private data class RoundState(
        var startedAtMs: Long = -1L,
        var outcomeAtMs: Long = -1L,
        var settledAtMs: Long = -1L,
        var observedWin: Double? = null,
        var settlementHash: String = "",
        var duplicateSettlements: Int = 0,
        var missingReported: Boolean = false
    )
}

class CrossLayerConsensus(private val capacity: Int = 64) {
    private val rounds = object : LinkedHashMap<String, MutableMap<CaptureLayer, LayerState>>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MutableMap<CaptureLayer, LayerState>>?): Boolean = size > capacity
    }
    private var repeatedConflicts = 0

    @Synchronized
    fun observe(event: ShieldEvent, evidence: CanonicalEvidence): FusionFinding? {
        val roundId = evidence.roundId
        if (roundId.isBlank()) return null
        val byLayer = rounds.getOrPut(roundId.take(160)) { linkedMapOf() }
        byLayer[evidence.layer] = LayerState(
            win = event.win,
            rulesVersion = evidence.rulesVersion,
            payloadHash = evidence.payloadHash,
            comparablePayload = evidence.coverage == CoverageState.COMPLETE && !evidence.truncated && evidence.analyzable && evidence.type in COMPARABLE_TYPES
        )
        if (byLayer.size < 2) return null
        val states = byLayer.values.toList()
        val signals = linkedSetOf<String>()
        val wins = states.mapNotNull { it.win }
        if (wins.size >= 2 && (wins.maxOrNull()!! - wins.minOrNull()!!) > 0.01) signals += "cross_layer_value_conflict"
        val rules = states.map { it.rulesVersion }.filter(String::isNotBlank).toSet()
        if (rules.size >= 2) signals += "cross_layer_rules_version_conflict"
        val payloads = states.filter { it.comparablePayload }.map { it.payloadHash }.filter(String::isNotBlank).toSet()
        if (payloads.size >= 2) signals += "cross_layer_payload_conflict"
        if (signals.isEmpty()) return null
        repeatedConflicts++
        if (repeatedConflicts < 2 && "cross_layer_value_conflict" !in signals) return null
        return FusionFinding(
            ShieldId.PARVATI,
            if ("cross_layer_value_conflict" in signals || signals.size >= 2) FusionSeverity.CRITICAL else FusionSeverity.WARNING,
            "independent_layer_conflict",
            "Independent observation layers did not agree for the same round. This is an integrity incompatibility, not an accusation.",
            signals + "independent_capture_layers",
            "consensus|$roundId|${signals.sorted().joinToString(",")}".take(220)
        )
    }

    @Synchronized fun reset() { rounds.clear(); repeatedConflicts = 0 }
    fun estimatedStateBytes(): Int = capacity * 384 + 4096

    private data class LayerState(val win: Double?, val rulesVersion: String, val payloadHash: String, val comparablePayload: Boolean)
    private companion object { val COMPARABLE_TYPES = setOf("round_settlement", "round_reveal", "balance_update") }
}
