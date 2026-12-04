package com.gaurishankar.pantheon

import android.content.Context
import android.os.BatteryManager
import android.net.TrafficStats
import android.os.Process
import android.view.MotionEvent
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Low-weight own-UID telemetry; no sensor or usage-stat permission is required. */
class BeaconMonitor(
    context: Context,
    private val coordinator: ShieldCoordinator
) {
    private val appContext = context.applicationContext
    private val running = AtomicBoolean(false)
    private val touchTimes = LongArray(32)
    private var touchCount = 0
    private var touchNext = 0
    private var job: Job? = null
    private var lastBytes = ownUidBytes()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        coordinator.activateBeacon()
        job = ShieldDispatchers.analysisScope.launch {
            while (running.get()) {
                val current = ownUidBytes()
                val delta = if (current >= 0L && lastBytes >= 0L) (current - lastBytes).coerceAtLeast(0L) else 0L
                lastBytes = current
                val battery = runCatching {
                    (appContext.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
                        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                }.getOrDefault(-1)
                val regularity = touchRegularity()
                coordinator.observeBeacon(delta, battery, regularity)
                delay(2_000L)
            }
        }
    }

    fun stop() {
        running.set(false)
        job?.cancel()
        job = null
    }

    fun recordTouch(event: MotionEvent) {
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return
        synchronized(touchTimes) {
            touchTimes[touchNext] = event.eventTime
            touchNext = (touchNext + 1) % touchTimes.size
            if (touchCount < touchTimes.size) touchCount++
        }
    }

    private fun touchRegularity(): Float = synchronized(touchTimes) {
        if (touchCount < 4) return@synchronized 0.5f
        val ordered = LongArray(touchCount) { index ->
            val start = if (touchCount == touchTimes.size) touchNext else 0
            touchTimes[(start + index) % touchTimes.size]
        }
        val gaps = LongArray(ordered.size - 1) { index -> (ordered[index + 1] - ordered[index]).coerceAtLeast(1L) }
        val mean = gaps.average()
        if (mean <= 0.0) return@synchronized 0.5f
        val variance = gaps.fold(0.0) { acc, value ->
            val d = value - mean
            acc + d * d
        } / gaps.size
        val cv = kotlin.math.sqrt(variance) / mean
        // Very exact repeated intervals look automated; natural variation scores higher.
        (cv / 0.35).toFloat().coerceIn(0f, 1f)
    }

    private fun ownUidBytes(): Long {
        val uid = Process.myUid()
        val rx = TrafficStats.getUidRxBytes(uid)
        val tx = TrafficStats.getUidTxBytes(uid)
        if (rx == TrafficStats.UNSUPPORTED.toLong() || tx == TrafficStats.UNSUPPORTED.toLong()) return -1L
        return rx.coerceAtLeast(0L) + tx.coerceAtLeast(0L)
    }
}
