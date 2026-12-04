package com.gaurishankar.pantheon

import com.gaurishankar.pantheon.proofshield.CanonicalEventTaxonomy
import com.gaurishankar.pantheon.proofshield.EvidencePriority
import java.util.ArrayDeque
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Priority-aware, strictly bounded ingress for every Shield event.
 *
 * Critical evidence is never silently evicted. Rejections are counted and surfaced by the
 * coordinator. One consumer receives critical events first while FIFO is preserved per priority.
 */
class ShieldEventIngress(
    private val criticalCapacity: Int = 512,
    private val normalCapacity: Int = 1024,
    private val telemetryCapacity: Int = 2048
) : AutoCloseable {
    enum class Priority { CRITICAL, NORMAL, TELEMETRY }

    data class Snapshot(
        val queuedCritical: Int,
        val queuedNormal: Int,
        val queuedTelemetry: Int,
        val accepted: Long,
        val telemetryShed: Long,
        val normalRejected: Long,
        val criticalRejected: Long,
        val highWatermark: Int,
        val closed: Boolean
    ) {
        val queued: Int get() = queuedCritical + queuedNormal + queuedTelemetry
    }

    private val critical = ArrayDeque<ShieldEvent>(criticalCapacity)
    private val normal = ArrayDeque<ShieldEvent>(normalCapacity)
    private val telemetry = ArrayDeque<ShieldEvent>(telemetryCapacity)
    private val available = Semaphore(0)
    private val closed = AtomicBoolean(false)
    private var accepted = 0L
    private var telemetryShed = 0L
    private var normalRejected = 0L
    private var criticalRejected = 0L
    private var highWatermark = 0

    fun offer(event: ShieldEvent): Boolean {
        val acceptedNow = synchronized(this) {
            if (closed.get()) {
                countRejection(priorityOf(event))
                false
            } else {
                val priority = priorityOf(event)
                val queue = queueFor(priority)
                val capacity = capacityFor(priority)
                if (queue.size >= capacity) {
                    countRejection(priority)
                    false
                } else {
                    queue.addLast(event)
                    accepted++
                    highWatermark = maxOf(highWatermark, critical.size + normal.size + telemetry.size)
                    true
                }
            }
        }
        if (acceptedNow) available.release()
        return acceptedNow
    }

    /** Returns null only after timeout or close with no remaining events. */
    fun take(timeoutMs: Long = 500L): ShieldEvent? {
        if (!available.tryAcquire(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)) return null
        return synchronized(this) {
            when {
                critical.isNotEmpty() -> critical.removeFirst()
                normal.isNotEmpty() -> normal.removeFirst()
                telemetry.isNotEmpty() -> telemetry.removeFirst()
                else -> null // Defensive: permit and queue should remain balanced.
            }
        }
    }

    @Synchronized
    fun snapshot(): Snapshot = Snapshot(
        queuedCritical = critical.size,
        queuedNormal = normal.size,
        queuedTelemetry = telemetry.size,
        accepted = accepted,
        telemetryShed = telemetryShed,
        normalRejected = normalRejected,
        criticalRejected = criticalRejected,
        highWatermark = highWatermark,
        closed = closed.get()
    )

    override fun close() {
        closed.set(true)
    }

    private fun queueFor(priority: Priority): ArrayDeque<ShieldEvent> = when (priority) {
        Priority.CRITICAL -> critical
        Priority.NORMAL -> normal
        Priority.TELEMETRY -> telemetry
    }

    private fun capacityFor(priority: Priority): Int = when (priority) {
        Priority.CRITICAL -> criticalCapacity
        Priority.NORMAL -> normalCapacity
        Priority.TELEMETRY -> telemetryCapacity
    }

    private fun countRejection(priority: Priority) {
        when (priority) {
            Priority.CRITICAL -> criticalRejected++
            Priority.NORMAL -> normalRejected++
            Priority.TELEMETRY -> telemetryShed++
        }
    }

    companion object {
        fun priorityOf(event: ShieldEvent): Priority {
            val canonical = ShieldEventEvidenceAdapter.canonicalize(event, event.journeyId, ShieldRing.BEACON)
            return when (canonical.context.priority) {
                EvidencePriority.CRITICAL -> Priority.CRITICAL
                EvidencePriority.NORMAL -> Priority.NORMAL
                EvidencePriority.TELEMETRY -> Priority.TELEMETRY
            }
        }

        fun priorityOf(type: String): Priority = when (CanonicalEventTaxonomy.priorityOfLegacyType(type)) {
            EvidencePriority.CRITICAL -> Priority.CRITICAL
            EvidencePriority.NORMAL -> Priority.NORMAL
            EvidencePriority.TELEMETRY -> Priority.TELEMETRY
        }
    }
}
