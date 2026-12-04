package com.gaurishankar.pantheon.proofshield

import java.util.ArrayDeque
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Canonical immediate fan-out for Shield evidence.
 *
 * The previous implementation called these bounded collections "queues" but never drained them,
 * eventually rejecting critical evidence. They are now explicitly bounded recent-history buffers;
 * publication and listener delivery happen immediately. Buffer eviction is not evidence loss.
 */
class EvidenceBus(
    private val criticalCapacity: Int = 256,
    private val normalCapacity: Int = 512,
    private val telemetryCapacity: Int = 1024,
    private val dedupeCapacity: Int = 4096,
    private val normalizer: EvidenceNormalizer = EvidenceNormalizer(),
    initialSequence: Long = 0L
) {
    private val sequence = AtomicLong(initialSequence.coerceAtLeast(0L))
    private val criticalRecent = ArrayDeque<CanonicalEvidence>(criticalCapacity)
    private val normalRecent = ArrayDeque<CanonicalEvidence>(normalCapacity)
    private val telemetryRecent = ArrayDeque<CanonicalEvidence>(telemetryCapacity)
    private val seen = object : LinkedHashMap<String, Unit>(dedupeCapacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?): Boolean = size > dedupeCapacity
    }
    private val coverage = linkedMapOf<String, MutableCoverage>()
    private val listeners = mutableListOf<(CanonicalEvidence) -> Unit>()
    private var accepted = 0L
    private var duplicateEvents = 0L
    private var listenerFailures = 0L

    @Synchronized fun subscribe(listener: (CanonicalEvidence) -> Unit) { listeners += listener }

    fun publish(raw: RawEvidence, adapters: List<ProviderAdapter> = emptyList()): CanonicalEvidence? {
        val delivery: Pair<CanonicalEvidence, List<(CanonicalEvidence) -> Unit>> = synchronized(this) {
            val dedupeKey = raw.sourceEventId.ifBlank { fallbackDedupeKey(raw) }
            if (seen.containsKey(dedupeKey)) {
                duplicateEvents++
                coverageFor(raw.type).duplicate++
                return null
            }
            val evidence = normalizer.normalize(sequence.incrementAndGet(), raw.copy(sourceEventId = dedupeKey), adapters)
            seen[dedupeKey] = Unit
            accepted++
            remember(evidence)
            when (evidence.coverage) {
                CoverageState.COMPLETE -> coverageFor(evidence.type).complete++
                CoverageState.PARTIAL -> coverageFor(evidence.type).partial++
                CoverageState.MISSING -> coverageFor(evidence.type).missing++
                CoverageState.DUPLICATE -> coverageFor(evidence.type).duplicate++
            }
            evidence to listeners.toList()
        }
        delivery.second.forEach { listener ->
            runCatching { listener(delivery.first) }.onFailure { synchronized(this) { listenerFailures++ } }
        }
        return delivery.first
    }

    /** Recent-history access retained for diagnostics/tests; these are not processing queues. */
    @Synchronized fun pollCritical(): CanonicalEvidence? = if (criticalRecent.isEmpty()) null else criticalRecent.removeFirst()
    @Synchronized fun pollNormal(): CanonicalEvidence? = if (normalRecent.isEmpty()) null else normalRecent.removeFirst()
    @Synchronized fun pollTelemetry(): CanonicalEvidence? = if (telemetryRecent.isEmpty()) null else telemetryRecent.removeFirst()

    @Synchronized fun recent(limit: Int = 100): List<CanonicalEvidence> =
        (criticalRecent.toList() + normalRecent.toList() + telemetryRecent.toList())
            .sortedByDescending { it.sequence }
            .take(limit.coerceIn(1, 1024))

    @Synchronized fun snapshot(): EvidenceBusSnapshot = EvidenceBusSnapshot(
        accepted = accepted,
        queueCritical = criticalRecent.size,
        queueNormal = normalRecent.size,
        queueTelemetry = telemetryRecent.size,
        losses = EvidenceLossSnapshot(
            duplicateEvents = duplicateEvents,
            criticalRejected = 0L,
            normalDropped = 0L,
            telemetryDropped = 0L,
            listenerFailures = listenerFailures
        ),
        coverage = coverage.entries.map { (type, value) -> CoverageEntry(type, value.complete, value.partial, value.missing, value.duplicate) }
    )

    @Synchronized private fun remember(evidence: CanonicalEvidence) {
        val buffer = when (evidence.priority) {
            EvidencePriority.CRITICAL -> criticalRecent
            EvidencePriority.NORMAL -> normalRecent
            EvidencePriority.TELEMETRY -> telemetryRecent
        }
        val capacity = when (evidence.priority) {
            EvidencePriority.CRITICAL -> criticalCapacity
            EvidencePriority.NORMAL -> normalCapacity
            EvidencePriority.TELEMETRY -> telemetryCapacity
        }
        while (buffer.size >= capacity) buffer.removeFirst()
        buffer.addLast(evidence)
    }

    private fun coverageFor(type: String): MutableCoverage = coverage.getOrPut(type.take(80)) { MutableCoverage() }
    private fun fallbackDedupeKey(raw: RawEvidence): String = listOf(
        raw.layer.name, raw.type, raw.requestId, raw.suppliedRoundId, raw.timestampMs.toString(), raw.url.take(256)
    ).joinToString("|")
    private class MutableCoverage(var complete: Long = 0, var partial: Long = 0, var missing: Long = 0, var duplicate: Long = 0)
}
