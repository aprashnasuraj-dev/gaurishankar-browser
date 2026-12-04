package com.gaurishankar.pantheon.proofcore

import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

object CheckpointVerifier {
    fun verify(value: SignedCheckpoint): Boolean = runCatching {
        val keyAlgorithm = when {
            value.algorithm.contains("ECDSA", ignoreCase = true) -> "EC"
            value.algorithm.contains("RSA", ignoreCase = true) -> "RSA"
            else -> return false
        }
        val publicKey = KeyFactory.getInstance(keyAlgorithm).generatePublic(X509EncodedKeySpec(value.publicKey))
        val derivedSignerId = ProofCrypto.sha256Hex(publicKey.encoded).take(24)
        if (derivedSignerId != value.checkpoint.signerId) return false
        Signature.getInstance(value.algorithm).run {
            initVerify(publicKey)
            update(CheckpointCodec.signingPayload(value.checkpoint))
            verify(value.signature)
        }
    }.getOrDefault(false)
}
