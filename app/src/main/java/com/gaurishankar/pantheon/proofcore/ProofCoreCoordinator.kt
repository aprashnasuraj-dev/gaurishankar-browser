package com.gaurishankar.pantheon.proofcore

import com.gaurishankar.pantheon.proofshield.CanonicalEvidence
import com.gaurishankar.pantheon.proofshield.EvidencePriority
import com.gaurishankar.pantheon.proofshield.ProofGrade
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Durable critical-evidence chain.
 *
 * Critical evidence is encrypted to the WAL before entering the bounded worker queue. The caller
 * applies backpressure rather than evicting or reordering critical events. On process restart the
 * journal is replayed before new evidence can be assigned a sequence.
 */
class ProofCoreCoordinator(
    queueCapacity: Int = 512,
    private val journal: CriticalEvidenceJournal? = null
) : AutoCloseable {
    private val queue = ArrayBlockingQueue<CanonicalEvidence>(queueCapacity.coerceAtLeast(1))
    private val chain = EvidenceChain()
    private val running = AtomicBoolean(true)
    private val inFlight = AtomicInteger(0)
    private val rejected = AtomicLong(0)
    private val idleMonitor = Object()
    private val recoveredAtStartup: List<CanonicalEvidence> = journal?.recover().orEmpty()
    private val worker: Thread

    init {
        recoveredAtStartup.forEach(chain::append)
        worker = Thread({ runWorker() }, "Pantheon-ProofCore").apply {
            isDaemon = true
            start()
        }
    }

    fun submit(evidence: CanonicalEvidence): Boolean {
        if (evidence.priority != EvidencePriority.CRITICAL) return true
        if (journal != null && !journal.append(evidence)) {
            rejected.incrementAndGet()
            return false
        }
        return try {
            // Backpressure is intentional: the browser remains on its own process/thread while the
            // analysis worker waits for the proof worker. This preserves critical FIFO semantics.
            queue.put(evidence)
            true
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            rejected.incrementAndGet()
            false
        }
    }

    fun awaitIdle(timeoutMs: Long = 5_000L): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(1L))
        synchronized(idleMonitor) {
            while (!(queue.isEmpty() && inFlight.get() == 0)) {
                val remainingNanos = deadline - System.nanoTime()
                if (remainingNanos <= 0L) return false
                val waitMillis = TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceIn(1L, 50L)
                idleMonitor.wait(waitMillis)
            }
            return true
        }
    }

    fun signCheckpoint(
        signer: CheckpointSigner,
        coverageManifestHash: String,
        proofGrade: ProofGrade,
        createdAtMs: Long = System.currentTimeMillis()
    ): SignedCheckpoint {
        check(awaitIdle()) { "ProofCore queue did not become idle" }
        return signer.sign(chain.checkpoint(signer.signerId, createdAtMs, coverageManifestHash, proofGrade))
    }

    /** Compatibility path always produces an explicitly incomplete checkpoint. */
    fun signCheckpoint(signer: CheckpointSigner, createdAtMs: Long = System.currentTimeMillis()): SignedCheckpoint =
        signCheckpoint(signer, coverageManifestHash = "", proofGrade = ProofGrade.P0_INCOMPLETE, createdAtMs = createdAtMs)

    fun entries(): List<ChainedEvidence> {
        awaitIdle()
        return chain.snapshot()
    }

    fun lastEvidenceSequence(): Long = chain.lastEvidenceSequence()

    fun snapshot(): ProofCoreSnapshot {
        val integrity = chain.integritySnapshot()
        val journalState = journal?.snapshot()
        return ProofCoreSnapshot(
            chainedEvents = chain.eventCount(),
            pendingEvents = queue.size,
            rejectedEvents = rejected.get(),
            chainHead = chain.chainHead(),
            lastEvidenceSequence = chain.lastEvidenceSequence(),
            integrityAnchor = integrity.anchorHash,
            sequenceGaps = integrity.sequenceGaps,
            sequenceRegressions = integrity.sequenceRegressions,
            timestampRegressions = integrity.timestampRegressions,
            duplicateSourceIds = integrity.duplicateSourceIds,
            strictIntegrity = integrity.strict,
            journalRecoveredEvents = journalState?.recoveredEvents ?: 0L,
            journalDurableAppends = journalState?.durableAppends ?: 0L,
            journalWriteFailures = journalState?.writeFailures ?: 0L,
            journalFullRejections = journalState?.fullRejections ?: 0L,
            journalCorruptRecords = journalState?.corruptRecords ?: 0L,
            journalTruncatedBytes = journalState?.truncatedBytes ?: 0L,
            journalFileBytes = journalState?.fileBytes ?: 0L
        )
    }

    override fun close() {
        running.set(false)
        worker.interrupt()
        worker.join(1_000L)
    }

    private fun runWorker() {
        while (running.get() || queue.isNotEmpty()) {
            val item = try {
                queue.poll(250, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                null
            } ?: continue
            inFlight.incrementAndGet()
            try {
                chain.append(item)
            } finally {
                inFlight.decrementAndGet()
                synchronized(idleMonitor) { idleMonitor.notifyAll() }
            }
        }
        synchronized(idleMonitor) { idleMonitor.notifyAll() }
    }
}
