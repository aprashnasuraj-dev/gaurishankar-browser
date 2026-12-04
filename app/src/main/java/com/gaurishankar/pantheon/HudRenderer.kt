package com.gaurishankar.pantheon

import android.graphics.Color
import android.view.View
import android.widget.TextView
import java.util.Locale

class HudRenderer(
    private val summary: TextView,
    private val dots: TextView,
    private val verdict: TextView,
    private val rtp: TextView,
    private val modules: TextView,
    private val alerts: TextView,
    private val banner: TextView
) {
    fun render(state: ShieldState) {
        summary.text = "⚡ Shield: ${state.ring.displayName()}"
        summary.setTextColor(colorForVerdict(state.verdict))
        dots.text = listOf(state.shiva, state.ganesha, state.krishna, state.arjuna).joinToString("  ") { dot(it) }
        verdict.text = state.verdict.label
        rtp.text = "Estimated confidence ${String.format(Locale.US, "%.2f", state.confidenceScore)} · RTP ${state.observedRtp?.let { String.format(Locale.US, "%.2f%%", it) } ?: "hidden until 21 valid rounds"}"
        val breaker = if (state.globalBreakerTripped) "reset" else "ready"
        modules.text = buildString {
            append("Shiva ${label(state.shiva)} · Ganesha ${label(state.ganesha)}\n")
            append("Krishna ${label(state.krishna)} · Arjuna ${label(state.arjuna)}\n")
            append("Valid rounds ${state.completeRounds} · Partial ${state.partialRounds} · Balance ${state.balanceUpdates}\n")
            append("Config ${state.configurationObservations} · Outcome-only ${state.outcomeOnlyObservations}\n")
            append("Provider adapter ${state.providerAdapterStatus} · Estimated confidence ${String.format(Locale.US, "%.0f%%", state.providerAdapterConfidence * 100f)} · Endpoints ${state.providerEndpointPatterns}\n")
            append("Mapped fields ${state.providerMappedFields} · Schema paths ${state.providerSchemaPaths}${state.providerLastRevisionReason.takeIf(String::isNotBlank)?.let { " · ${it.take(72)}" }.orEmpty()}\n")
            append("Adapter rounds ${state.providerReconciledRounds}/${state.completeRounds} reconciled · Revision ${state.providerAdapterVersion} · Gates ${if (state.providerValidationGatesPassed) "passed" else "pending"}\n")
            append("Adapter store ${if (state.providerPersistenceHealthy) "healthy" else "DEGRADED"} · Saved ${state.providerPersistedAdapters}${state.providerPersistenceMessage.takeIf(String::isNotBlank)?.let { " · ${it.take(72)}" }.orEmpty()}\n")
            append("Financial interpretation ${if (state.providerFinancialAnalysisSuspended) "SUSPENDED" else "enabled"} · Suppressed ${state.providerSuppressedFinancialEvents}\n")
            val wsHash = state.lastWebsocketFrameHash.take(12).ifBlank { if (state.sensitiveWebsocketFrames > 0L) "withheld" else "none" }
            val wsScope = if (state.lastWebsocketHashComplete) "complete" else "bounded/withheld"
            append("WebSocket ${state.websocketFrames} · Sensitive ${state.sensitiveWebsocketFrames} · Last ${state.lastWebsocketFrameBytes} B ${state.lastWebsocketDirection.ifBlank { "unknown" }}\n")
            append("WS ${state.lastWebsocketPayloadKind.ifBlank { "none" }} · Hash $wsHash ($wsScope)\n")
            append("Latency ${state.latencyAnomalies} · Drift ${state.configDrifts} · Evidence ${state.evidenceEvents}\n")
            append("Echo FP ${state.echoFingerprints} · Structures ${state.echoRequestStructures} · Redirect bursts ${state.echoRedirectBursts}\n")
            append("Beacon ${state.beaconSamples} · Net Δ ${state.beaconNetworkDeltaBytes} B · Battery ${state.beaconBatteryPercent.takeIf { it >= 0 } ?: "?"}%\n")
            append("Breaker $breaker · Epoch ${state.evidenceEpochIndex} · ${state.engineMessage}")
        }
        alerts.text = if (state.alerts.isEmpty()) "No current findings." else state.alerts.joinToString("\n• ", prefix = "• ")
        val urgent = state.alerts.firstOrNull { alert ->
            alert.contains("anomaly", true) || alert.contains("burst", true) || alert.contains("drift", true)
        }
        if (urgent == null) banner.visibility = View.GONE else {
            banner.text = urgent
            banner.visibility = View.VISIBLE
        }
    }

    private fun ShieldRing.displayName(): String = when (this) {
        ShieldRing.PRIME -> "Prime"
        ShieldRing.ECHO -> "Echo"
        ShieldRing.BEACON -> "Beacon"
    }

    private fun label(health: ModuleHealth): String =
        health.name.lowercase().replaceFirstChar { it.uppercase() }
    private fun dot(health: ModuleHealth): String = when (health) {
        ModuleHealth.LEARNING -> "◌"
        ModuleHealth.ACTIVE -> "●"
        ModuleHealth.WARNING -> "▲"
        ModuleHealth.CRITICAL -> "■"
    }
    private fun colorForVerdict(verdict: OverallVerdict): Int = when (verdict) {
        OverallVerdict.LEARNING, OverallVerdict.RELIABLE -> Color.rgb(117, 255, 171)
        OverallVerdict.CAUTION -> Color.rgb(255, 214, 165)
        OverallVerdict.DEGRADED -> Color.rgb(160, 210, 255)
        OverallVerdict.STOP -> Color.rgb(255, 140, 140)
    }
}
