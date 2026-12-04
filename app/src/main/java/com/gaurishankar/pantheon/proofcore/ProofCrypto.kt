package com.gaurishankar.pantheon.proofcore

import java.security.MessageDigest

internal object ProofCrypto {
    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
    fun sha256Hex(bytes: ByteArray): String = hex(sha256(bytes))
    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
    fun unhex(value: String): ByteArray {
        require(value.length % 2 == 0) { "invalid hex length" }
        return ByteArray(value.length / 2) { index ->
            value.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }
}
