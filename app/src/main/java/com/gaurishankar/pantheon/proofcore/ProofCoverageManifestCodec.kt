package com.gaurishankar.pantheon.proofcore

import com.gaurishankar.pantheon.proofshield.ProofGrade
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

object ProofCoverageManifestCodec {
    private const val CODEC_VERSION = 1

    fun encode(value: ProofCoverageManifest): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(CODEC_VERSION)
            out.writeInt(value.formatVersion)
            out.writeLong(value.generatedAtMs)
            out.writeLong(value.totalCanonicalEvents)
            out.writeLong(value.chainedEvents)
            out.writeLong(value.completeRounds)
            out.writeLong(value.partialRounds)
            out.writeLong(value.captureGaps)
            out.writeLong(value.opaquePayloads)
            out.writeLong(value.decodedPayloads)
            out.writeLong(value.processResets)
            out.writeLong(value.rejectedCriticalEvents)
            out.writeMap(value.eventTypeCounts)
            out.writeMap(value.coverageCounts)
            out.writeInt(value.limitations.size)
            value.limitations.sorted().forEach { out.writeString(it) }
            out.writeString(value.proofGrade.name)
            out.writeString(value.explanation)
        }
    }.toByteArray()

    fun decode(bytes: ByteArray): ProofCoverageManifest = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        require(input.readInt() == CODEC_VERSION) { "unsupported coverage manifest codec" }
        ProofCoverageManifest(
            formatVersion = input.readInt(),
            generatedAtMs = input.readLong(),
            totalCanonicalEvents = input.readLong(),
            chainedEvents = input.readLong(),
            completeRounds = input.readLong(),
            partialRounds = input.readLong(),
            captureGaps = input.readLong(),
            opaquePayloads = input.readLong(),
            decodedPayloads = input.readLong(),
            processResets = input.readLong(),
            rejectedCriticalEvents = input.readLong(),
            eventTypeCounts = input.readMap(),
            coverageCounts = input.readMap(),
            limitations = buildSet { repeat(input.readInt().also { require(it in 0..4096) }) { add(input.readString()) } },
            proofGrade = ProofGrade.valueOf(input.readString()),
            explanation = input.readString()
        )
    }

    private fun DataOutputStream.writeMap(value: Map<String, Long>) {
        writeInt(value.size)
        value.toSortedMap().forEach { (key, count) -> writeString(key); writeLong(count) }
    }
    private fun DataInputStream.readMap(): Map<String, Long> = buildMap {
        repeat(readInt().also { require(it in 0..8192) }) { put(readString(), readLong()) }
    }
    private fun DataOutputStream.writeString(value: String) { val bytes = value.toByteArray(Charsets.UTF_8); writeInt(bytes.size); write(bytes) }
    private fun DataInputStream.readString(): String {
        val size = readInt(); require(size in 0..1_000_000); return ByteArray(size).also(::readFully).toString(Charsets.UTF_8)
    }
}
