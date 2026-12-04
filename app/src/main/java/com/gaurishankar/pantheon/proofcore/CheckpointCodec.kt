package com.gaurishankar.pantheon.proofcore

import com.gaurishankar.pantheon.proofshield.ProofGrade
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

object CheckpointCodec {
    private const val VERSION = 2

    fun signingPayload(value: EvidenceCheckpoint): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(VERSION)
            out.writeInt(value.formatVersion)
            out.writeString(value.chainHead)
            out.writeLong(value.eventCount)
            out.writeLong(value.lastEvidenceSequence)
            out.writeLong(value.createdAtMs)
            out.writeString(value.signerId)
            out.writeString(value.coverageManifestHash)
            out.writeString(value.proofGrade.name)
        }
    }.toByteArray()

    fun encode(value: SignedCheckpoint): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            val payload = signingPayload(value.checkpoint)
            out.writeInt(VERSION)
            out.writeBytes(payload)
            out.writeString(value.algorithm)
            out.writeString(value.securityLevel.name)
            out.writeBytes(value.signature)
            out.writeBytes(value.publicKey)
            out.writeInt(value.certificateChain.size)
            value.certificateChain.forEach { out.writeBytes(it) }
            out.writeBoolean(value.attestationChallenge != null)
            value.attestationChallenge?.let { out.writeBytes(it) }
        }
    }.toByteArray()

    fun decode(bytes: ByteArray): SignedCheckpoint = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        val outerVersion = input.readInt()
        require(outerVersion in 1..VERSION) { "unsupported signed checkpoint version" }
        val checkpoint = decodeSigningPayload(input.readBytes())
        val algorithm = input.readString()
        val security = SigningSecurityLevel.valueOf(input.readString())
        val signature = input.readBytes()
        val publicKey = input.readBytes()
        val certCount = input.readInt().also { require(it in 0..32) }
        val certificates = List(certCount) { input.readBytes() }
        val challenge = if (input.readBoolean()) input.readBytes() else null
        SignedCheckpoint(checkpoint, algorithm, signature, publicKey, certificates, security, challenge)
    }

    private fun decodeSigningPayload(bytes: ByteArray): EvidenceCheckpoint = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        val payloadVersion = input.readInt()
        require(payloadVersion in 1..VERSION) { "unsupported payload version" }
        val formatVersion = input.readInt()
        val chainHead = input.readString()
        val eventCount = input.readLong()
        val lastEvidenceSequence = input.readLong()
        val createdAtMs = input.readLong()
        val signerId = input.readString()
        if (payloadVersion == 1) {
            EvidenceCheckpoint(
                formatVersion = formatVersion,
                chainHead = chainHead,
                eventCount = eventCount,
                lastEvidenceSequence = lastEvidenceSequence,
                createdAtMs = createdAtMs,
                signerId = signerId,
                coverageManifestHash = "",
                proofGrade = if (eventCount > 0) ProofGrade.P1_OBSERVATION else ProofGrade.P0_INCOMPLETE
            )
        } else {
            EvidenceCheckpoint(
                formatVersion = formatVersion,
                chainHead = chainHead,
                eventCount = eventCount,
                lastEvidenceSequence = lastEvidenceSequence,
                createdAtMs = createdAtMs,
                signerId = signerId,
                coverageManifestHash = input.readString(),
                proofGrade = ProofGrade.valueOf(input.readString())
            )
        }
    }

    private fun DataOutputStream.writeString(value: String) = writeBytes(value.toByteArray(Charsets.UTF_8))
    private fun DataOutputStream.writeBytes(value: ByteArray) { writeInt(value.size); write(value) }
    private fun DataInputStream.readString(): String = readBytes().toString(Charsets.UTF_8)
    private fun DataInputStream.readBytes(): ByteArray {
        val size = readInt(); require(size in 0..4_000_000) { "invalid byte array size: $size" }
        return ByteArray(size).also(::readFully)
    }
}
