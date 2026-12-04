package com.gaurishankar.pantheon.proofcore

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec

class JcaCheckpointSigner private constructor(private val keyPair: KeyPair) : CheckpointSigner {
    override val signerId: String = ProofCrypto.sha256Hex(keyPair.public.encoded).take(24)

    override fun sign(checkpoint: EvidenceCheckpoint): SignedCheckpoint {
        require(checkpoint.signerId == signerId) { "checkpoint signer ID mismatch" }
        val signature = Signature.getInstance(ALGORITHM).apply {
            initSign(keyPair.private)
            update(CheckpointCodec.signingPayload(checkpoint))
        }.sign()
        return SignedCheckpoint(
            checkpoint = checkpoint,
            algorithm = ALGORITHM,
            signature = signature,
            publicKey = keyPair.public.encoded,
            certificateChain = emptyList(),
            securityLevel = SigningSecurityLevel.SOFTWARE
        )
    }

    companion object {
        const val ALGORITHM = "SHA256withECDSA"
        fun create(): JcaCheckpointSigner {
            val generator = KeyPairGenerator.getInstance("EC")
            generator.initialize(ECGenParameterSpec("secp256r1"))
            return JcaCheckpointSigner(generator.generateKeyPair())
        }
    }
}
