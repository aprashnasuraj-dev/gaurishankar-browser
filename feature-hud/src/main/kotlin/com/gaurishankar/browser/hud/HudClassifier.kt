package com.gaurishankar.browser.hud

/**
 * Dependency-light HUD classifier reconstructed from the September 2026
 * Gaurishankar Browser blueprint. Signal acquisition remains outside this JVM
 * module; Android/Gecko adapters must convert observed signals into HudSignals.
 */
data class HudSignals(
    val navigationMs: Long,
    val ttfbMs: Long? = null,
    val longTaskMs: Long = 0L,
    val transferDone: Boolean = false,
    val observedRateKbps: Long? = null,
    val offline: Boolean = false,
    val retryBurst: Int = 0,
    val observedBytes: Long? = null,
    val originRttMs: Long? = null,
)

enum class SlowCause { NETWORK, SERVER, PAGE_OR_DEVICE, UNKNOWN }
enum class Confidence { LOW, MEDIUM, HIGH }

data class SlowCauseResult(
    val cause: SlowCause,
    val confidence: Confidence,
    val reason: String,
)

object HudClassifier {
    fun classify(signals: HudSignals): SlowCauseResult {
        val total = maxOf(signals.navigationMs, 1L)
        val serverShare = signals.ttfbMs?.div(total.toDouble())
        return when {
            signals.offline || signals.retryBurst >= 3 ->
                SlowCauseResult(SlowCause.NETWORK, Confidence.HIGH, "retries/offline")
            serverShare != null && serverShare > 0.60 ->
                SlowCauseResult(SlowCause.SERVER, Confidence.MEDIUM, "TTFB dominates")
            signals.longTaskMs > 1_000 && signals.transferDone ->
                SlowCauseResult(SlowCause.PAGE_OR_DEVICE, Confidence.MEDIUM, "main-thread work after transfer")
            signals.observedRateKbps != null && signals.observedRateKbps < 250 ->
                SlowCauseResult(SlowCause.NETWORK, Confidence.MEDIUM, "low observed transfer")
            else -> SlowCauseResult(SlowCause.UNKNOWN, Confidence.LOW, "insufficient evidence")
        }
    }
}
