package com.gaurishankar.browser.hud

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock

/** Passive-only signal collector. It never initiates traffic or performs a speed test. */
class AndroidHudSignalCollector(context: Context) {
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private val uid = Process.myUid()

    data class Window internal constructor(
        internal val startedElapsedMs: Long,
        internal val startRxBytes: Long?,
    )

    data class NetworkSnapshot(
        val offline: Boolean,
        val validated: Boolean,
        val metered: Boolean,
        val downstreamEstimateKbps: Int?,
    )

    fun startWindow(): Window = Window(SystemClock.elapsedRealtime(), uidRxBytes())

    fun networkSnapshot(): NetworkSnapshot {
        val network = connectivity.activeNetwork
        val caps = network?.let(connectivity::getNetworkCapabilities)
        val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val downstream = caps?.linkDownstreamBandwidthKbps?.takeIf { it > 0 }
        return NetworkSnapshot(
            offline = network == null || !hasInternet,
            validated = validated,
            metered = connectivity.isActiveNetworkMetered,
            downstreamEstimateKbps = downstream,
        )
    }

    fun finishWindow(
        window: Window,
        navigationMs: Long,
        ttfbMs: Long? = null,
        longTaskMs: Long = 0L,
        transferDone: Boolean = false,
        retryBurst: Int = 0,
        originRttMs: Long? = null,
    ): HudSignals {
        val elapsed = (SystemClock.elapsedRealtime() - window.startedElapsedMs).coerceAtLeast(1L)
        val endBytes = uidRxBytes()
        val delta = if (window.startRxBytes != null && endBytes != null && endBytes >= window.startRxBytes) {
            endBytes - window.startRxBytes
        } else null
        // Zero bytes is "no meaningful transfer sample" (for example cache/local content), not 0 kbps.
        // UID counters are app-wide, so this is a conservative observed-rate hint rather than a page-only meter.
        val rateKbps = delta?.takeIf { it > 0L }?.let { bytes ->
            val safeBits = bytes.coerceAtMost(Long.MAX_VALUE / 8L) * 8L
            (safeBits / elapsed).coerceAtLeast(0L)
        }
        val network = networkSnapshot()
        return HudSignals(
            navigationMs = navigationMs.coerceAtLeast(0L),
            ttfbMs = ttfbMs?.coerceAtLeast(0L),
            longTaskMs = longTaskMs.coerceAtLeast(0L),
            transferDone = transferDone,
            observedRateKbps = rateKbps,
            offline = network.offline,
            retryBurst = retryBurst.coerceAtLeast(0),
            observedBytes = delta,
            originRttMs = originRttMs?.coerceAtLeast(0L),
            linkEstimateKbps = network.downstreamEstimateKbps,
        )
    }

    private fun uidRxBytes(): Long? = TrafficStats.getUidRxBytes(uid).takeIf { it != TrafficStats.UNSUPPORTED.toLong() && it >= 0L }
}
