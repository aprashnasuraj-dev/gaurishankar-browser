package com.gaurishankar.pantheon

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Internal evidence namespace. It rotates every 300 seconds and can be force-rotated after a
 * confidence reset. It never changes Android or browser clocks.
 */
class EvidenceEpochManager(
    private val startedAtMs: Long = System.currentTimeMillis(),
    random: SecureRandom = SecureRandom()
) {
    private val sessionNonce = ByteArray(16).also(random::nextBytes)
    private val schedulerStarted = AtomicBoolean(false)
    private var generation = 0L
    private var anchorMs = startedAtMs
    private var current = buildEpoch(index = 0L, startMs = startedAtMs)

    @Synchronized
    fun current(nowMs: Long = System.currentTimeMillis()): EvidenceEpoch {
        rotateIfDueLocked(nowMs)
        return current
    }

    @Synchronized
    fun forceRotate(nowMs: Long = System.currentTimeMillis()): EvidenceEpoch {
        generation++
        anchorMs = nowMs
        current = buildEpoch(index = generation, startMs = nowMs)
        return current
    }

    /** Rotation work is owned by the shared serialized I/O worker. */
    fun start(onRotation: (EvidenceEpoch) -> Unit = {}) {
        if (!schedulerStarted.compareAndSet(false, true)) return
        ShieldDispatchers.ioScope.launch {
            var previousId = current().id
            while (isActive) {
                delay(1_000L)
                val epoch = current()
                if (epoch.id != previousId) {
                    previousId = epoch.id
                    onRotation(epoch)
                }
            }
        }
    }

    @Synchronized
    private fun rotateIfDueLocked(nowMs: Long) {
        val elapsed = (nowMs - anchorMs).coerceAtLeast(0L)
        val interval = elapsed / EPOCH_DURATION_MS
        if (interval <= 0L) return
        generation += interval
        anchorMs += interval * EPOCH_DURATION_MS
        current = buildEpoch(index = generation, startMs = anchorMs)
    }

    private fun buildEpoch(index: Long, startMs: Long): EvidenceEpoch = EvidenceEpoch(
        id = epochId(index, startMs),
        index = index,
        startedAtMs = startMs,
        expiresAtMs = startMs + EPOCH_DURATION_MS
    )

    private fun epochId(index: Long, startMs: Long): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(sessionNonce)
        digest.update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(index).array())
        digest.update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(startMs).array())
        return digest.digest().take(8).joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val EPOCH_DURATION_MS = 300_000L
    }
}
