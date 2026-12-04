package com.gaurishankar.pantheon.proofcore

import com.gaurishankar.pantheon.proofshield.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

object CanonicalEvidenceCodec {
    private const val VERSION = 1
    private const val MAX_STRING = 1_000_000

    fun encode(value: CanonicalEvidence): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(VERSION)
            out.writeLong(value.sequence)
            out.writeString(value.sourceEventId)
            out.writeString(value.type)
            out.writeString(value.layer.name)
            out.writeString(value.sessionId)
            out.writeString(value.journeyId)
            out.writeString(value.frameId)
            out.writeString(value.documentId)
            out.writeString(value.roundId)
            out.writeString(value.rulesVersion)
            out.writeString(value.requestId)
            out.writeString(value.url)
            out.writeLong(value.timestampMs)
            out.writeString(value.payloadKind.name)
            out.writeString(value.payloadHash)
            out.writeInt(value.capturedBytes)
            out.writeInt(value.originalBytes)
            out.writeBoolean(value.truncated)
            out.writeString(value.priority.name)
            out.writeString(value.coverage.name)
            out.writeBoolean(value.analyzable)
            out.writeInt(value.missingFields.size)
            value.missingFields.sorted().forEach { out.writeString(it) }
            val websocket = value.websocket
            out.writeBoolean(websocket != null)
            if (websocket != null) {
                out.writeString(websocket.direction.name)
                out.writeInt(websocket.opcode)
                out.writeInt(websocket.payloadLength)
                out.writeString(websocket.payloadHash)
            }
            val attributes = value.attributes.toSortedMap()
            out.writeInt(attributes.size)
            attributes.forEach { (key, item) -> out.writeString(key); out.writeString(item) }
        }
        return bytes.toByteArray()
    }

    fun decode(bytes: ByteArray): CanonicalEvidence = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        require(input.readInt() == VERSION) { "unsupported evidence version" }
        val sequence = input.readLong()
        val sourceEventId = input.readString()
        val type = input.readString()
        val layer = CaptureLayer.valueOf(input.readString())
        val sessionId = input.readString()
        val journeyId = input.readString()
        val frameId = input.readString()
        val documentId = input.readString()
        val roundId = input.readString()
        val rulesVersion = input.readString()
        val requestId = input.readString()
        val url = input.readString()
        val timestampMs = input.readLong()
        val payloadKind = PayloadKind.valueOf(input.readString())
        val payloadHash = input.readString()
        val capturedBytes = input.readInt()
        val originalBytes = input.readInt()
        val truncated = input.readBoolean()
        val priority = EvidencePriority.valueOf(input.readString())
        val coverage = CoverageState.valueOf(input.readString())
        val analyzable = input.readBoolean()
        val missingCount = input.readBoundedCount(1024)
        val missingFields = linkedSetOf<String>().apply { repeat(missingCount) { add(input.readString()) } }
        val websocket = if (input.readBoolean()) WebSocketMetadata(
            direction = WebSocketDirection.valueOf(input.readString()),
            opcode = input.readInt(),
            payloadLength = input.readInt(),
            payloadHash = input.readString()
        ) else null
        val attributeCount = input.readBoundedCount(1024)
        val attributes = linkedMapOf<String, String>().apply { repeat(attributeCount) { put(input.readString(), input.readString()) } }
        CanonicalEvidence(
            sequence, sourceEventId, type, layer, sessionId, journeyId, frameId, documentId,
            roundId, rulesVersion, requestId, url, timestampMs, payloadKind, payloadHash,
            capturedBytes, originalBytes, truncated, priority, coverage, analyzable,
            missingFields, websocket, attributes
        )
    }

    private fun DataOutputStream.writeString(value: String) {
        val encoded = value.toByteArray(Charsets.UTF_8)
        writeInt(encoded.size)
        write(encoded)
    }

    private fun DataInputStream.readString(): String {
        val size = readInt()
        require(size in 0..MAX_STRING) { "invalid string size: $size" }
        return ByteArray(size).also(::readFully).toString(Charsets.UTF_8)
    }

    private fun DataInputStream.readBoundedCount(max: Int): Int = readInt().also { require(it in 0..max) { "invalid collection count: $it" } }
}
