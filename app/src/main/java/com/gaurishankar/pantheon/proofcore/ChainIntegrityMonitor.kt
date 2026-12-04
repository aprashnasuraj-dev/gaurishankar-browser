package com.gaurishankar.pantheon.proofcore

import com.gaurishankar.pantheon.proofshield.CanonicalEvidence
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.LinkedHashMap

data class ChainIntegritySnapshot(
    val anchorHash: String,
    val sequenceGaps: Long,
    val sequenceRegressions: Long,
    val timestampRegressions: Long,
    val duplicateSourceIds: Long,
    val strict: Boolean
)

/** Parallel v2 domain-separated anchor. Legacy eventHash remains unchanged for fixture compatibility. */
class ChainIntegrityMonitor(private val sourceIdCapacity: Int = 256) {
    private var anchor = ProofCrypto.sha256("PANTHEON-PROOFCORE-V2\u0000".toByteArray())
    private var lastSequence = 0L
    private var lastTimestamp = -1L
    private var gaps = 0L
    private var regressions = 0L
    private var timestampRegressions = 0L
    private var duplicates = 0L
    private val sourceIds = object : LinkedHashMap<String, Unit>(sourceIdCapacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?): Boolean = size > sourceIdCapacity
    }

    @Synchronized
    fun append(chainIndex: Long, eventHash: String, evidence: CanonicalEvidence) {
        if (lastSequence > 0L && evidence.sequence > lastSequence + 1L) gaps += evidence.sequence - lastSequence - 1L
        if (lastSequence > 0L && evidence.sequence <= lastSequence) regressions++
        if (lastTimestamp >= 0L && evidence.timestampMs < lastTimestamp) timestampRegressions++
        if (evidence.sourceEventId.isNotBlank() && sourceIds.put(evidence.sourceEventId, Unit) != null) duplicates++
        lastSequence = maxOf(lastSequence, evidence.sequence)
        lastTimestamp = maxOf(lastTimestamp, evidence.timestampMs)
        val frame = ByteArrayOutputStream(256).also { bytes ->
            DataOutputStream(bytes).use { out ->
                out.write("PANTHEON-CHAIN-ANCHOR-V2\u0000".toByteArray())
                out.writeInt(anchor.size); out.write(anchor)
                out.writeLong(chainIndex)
                val hash = ProofCrypto.unhex(eventHash)
                out.writeInt(hash.size); out.write(hash)
                out.writeLong(evidence.sequence)
                out.writeLong(evidence.timestampMs)
                val source = evidence.sourceEventId.toByteArray()
                out.writeInt(source.size); out.write(source)
            }
        }.toByteArray()
        anchor = ProofCrypto.sha256(frame)
    }

    @Synchronized fun snapshot(): ChainIntegritySnapshot = ChainIntegritySnapshot(
        anchorHash = ProofCrypto.hex(anchor),
        sequenceGaps = gaps,
        sequenceRegressions = regressions,
        timestampRegressions = timestampRegressions,
        duplicateSourceIds = duplicates,
        strict = gaps == 0L && regressions == 0L && timestampRegressions == 0L && duplicates == 0L
    )
}
