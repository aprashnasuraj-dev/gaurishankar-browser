package com.gaurishankar.pantheon.proofcore

import com.gaurishankar.pantheon.proofshield.CanonicalEvidence
import java.io.ByteArrayOutputStream

class EvidenceChain {
    private val entries = mutableListOf<ChainedEvidence>()
    private val integrity = ChainIntegrityMonitor()
    private var head = ByteArray(32)

    @Synchronized fun append(evidence: CanonicalEvidence): ChainedEvidence {
        val previous = head.copyOf()
        val canonical = CanonicalEvidenceCodec.encode(evidence)
        head = ProofCrypto.sha256(ByteArrayOutputStream(previous.size + canonical.size).apply {
            write(previous)
            write(canonical)
        }.toByteArray())
        val entry = ChainedEvidence(
            chainIndex = entries.size.toLong() + 1,
            previousHash = ProofCrypto.hex(previous),
            eventHash = ProofCrypto.hex(head),
            evidence = evidence
        )
        entries += entry
        integrity.append(entry.chainIndex, entry.eventHash, evidence)
        return entry
    }

    @Synchronized fun snapshot(): List<ChainedEvidence> = entries.toList()
    @Synchronized fun chainHead(): String = ProofCrypto.hex(head)
    @Synchronized fun eventCount(): Long = entries.size.toLong()
    @Synchronized fun lastEvidenceSequence(): Long = entries.lastOrNull()?.evidence?.sequence ?: 0L
    @Synchronized fun integritySnapshot(): ChainIntegritySnapshot = integrity.snapshot()

    @Synchronized fun checkpoint(
        signerId: String,
        createdAtMs: Long,
        coverageManifestHash: String = "",
        proofGrade: com.gaurishankar.pantheon.proofshield.ProofGrade = com.gaurishankar.pantheon.proofshield.ProofGrade.P0_INCOMPLETE
    ): EvidenceCheckpoint = EvidenceCheckpoint(
        chainHead = chainHead(),
        eventCount = eventCount(),
        lastEvidenceSequence = lastEvidenceSequence(),
        createdAtMs = createdAtMs.coerceAtLeast(0L),
        signerId = signerId,
        coverageManifestHash = coverageManifestHash,
        proofGrade = proofGrade
    )

    companion object {
        fun verify(entries: List<ChainedEvidence>): List<String> {
            val errors = mutableListOf<String>()
            var previous = ByteArray(32)
            entries.forEachIndexed { index, entry ->
                val expectedIndex = index.toLong() + 1
                if (entry.chainIndex != expectedIndex) errors += "chain index ${entry.chainIndex} != $expectedIndex"
                if (entry.previousHash != ProofCrypto.hex(previous)) errors += "previous hash mismatch at $expectedIndex"
                val canonical = CanonicalEvidenceCodec.encode(entry.evidence)
                val expected = ProofCrypto.sha256(ByteArrayOutputStream(previous.size + canonical.size).apply {
                    write(previous); write(canonical)
                }.toByteArray())
                if (entry.eventHash != ProofCrypto.hex(expected)) errors += "event hash mismatch at $expectedIndex"
                previous = expected
            }
            return errors
        }
    }
}
