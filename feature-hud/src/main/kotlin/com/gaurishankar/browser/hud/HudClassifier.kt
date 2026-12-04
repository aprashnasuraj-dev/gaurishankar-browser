package com.gaurishankar.browser.hud

import com.gaurishankar.browser.model.Confidence
import com.gaurishankar.browser.model.HudAction
import com.gaurishankar.browser.model.HudState
import com.gaurishankar.browser.model.LoadStage
import com.gaurishankar.browser.model.SlowCause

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
    val linkEstimateKbps: Int? = null,
)

data class SlowCauseResult(
    val cause: SlowCause,
    val confidence: Confidence,
    val reason: String,
    val suggestedAction: HudAction,
)

object HudClassifier {
    fun classify(signals: HudSignals): SlowCauseResult {
        val total = maxOf(signals.navigationMs, 1L)
        val serverShare = signals.ttfbMs?.div(total.toDouble())
        return when {
            signals.offline || signals.retryBurst >= 3 ->
                SlowCauseResult(SlowCause.NETWORK, Confidence.HIGH, "retries/offline", HudAction.RETRY)
            serverShare != null && serverShare > 0.60 ->
                SlowCauseResult(SlowCause.SERVER, Confidence.MEDIUM, "TTFB dominates", HudAction.NONE)
            signals.longTaskMs > 1_000 && signals.transferDone ->
                SlowCauseResult(SlowCause.PAGE_OR_DEVICE, Confidence.MEDIUM, "main-thread work after transfer", HudAction.SWITCH_TEXT)
            signals.observedRateKbps != null && signals.observedRateKbps < 250 ->
                SlowCauseResult(SlowCause.NETWORK, Confidence.MEDIUM, "low observed transfer", HudAction.SWITCH_LITE)
            else -> SlowCauseResult(SlowCause.UNKNOWN, Confidence.LOW, "insufficient evidence", HudAction.NONE)
        }
    }

    fun toState(signals: HudSignals, stage: LoadStage): HudState {
        val result = classify(signals)
        return HudState(
            stage = stage,
            observedBytes = signals.observedBytes,
            observedRateKbps = signals.observedRateKbps,
            originRttMs = signals.originRttMs,
            serverWaitMs = signals.ttfbMs,
            linkEstimateKbps = signals.linkEstimateKbps,
            cause = result.cause,
            confidence = result.confidence,
            suggestedAction = result.suggestedAction,
        )
    }
}
