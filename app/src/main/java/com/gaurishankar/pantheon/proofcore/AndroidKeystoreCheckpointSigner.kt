package com.gaurishankar.pantheon.proofcore

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec

class AndroidKeystoreCheckpointSigner(
    private val alias: String = "pantheon_proofcore_checkpoint_v1",
    challenge: ByteArray? = null
) : CheckpointSigner {
    private val challengeBytes = challenge?.copyOf() ?: ByteArray(32).also(SecureRandom()::nextBytes)
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    @Volatile private var attestationEnabled = false
    private val certificate get() = keyStore.getCertificate(alias) ?: error("checkpoint certificate unavailable")
    override val signerId: String
        get() { ensureKey(); return ProofCrypto.sha256Hex(certificate.publicKey.encoded).take(24) }

    override fun sign(checkpoint: EvidenceCheckpoint): SignedCheckpoint {
        ensureKey()
        require(checkpoint.signerId == signerId) { "checkpoint signer ID mismatch" }
        val entry = keyStore.getEntry(alias, null) as? KeyStore.PrivateKeyEntry ?: error("checkpoint private key unavailable")
        val signature = Signature.getInstance(ALGORITHM).apply {
            initSign(entry.privateKey)
            update(CheckpointCodec.signingPayload(checkpoint))
        }.sign()
        val certificates = entry.certificateChain?.map { it.encoded } ?: emptyList()
        return SignedCheckpoint(
            checkpoint = checkpoint,
            algorithm = ALGORITHM,
            signature = signature,
            publicKey = entry.certificate.publicKey.encoded,
            certificateChain = certificates,
            securityLevel = securityLevel(entry),
            attestationChallenge = if (attestationEnabled) challengeBytes.copyOf() else null
        )
    }

    private fun ensureKey() {
        if (keyStore.containsAlias(alias)) {
            attestationEnabled = (keyStore.getCertificateChain(alias)?.size ?: 0) > 1
            return
        }
        if (Build.VERSION.SDK_INT >= 28) {
            try { generate(strongBox = true, includeAttestation = true); return } catch (_: StrongBoxUnavailableException) {} catch (_: Throwable) {}
        }
        try { generate(strongBox = false, includeAttestation = true); return } catch (_: Throwable) {}
        generate(strongBox = false, includeAttestation = false)
    }

    private fun generate(strongBox: Boolean, includeAttestation: Boolean) {
        val builder = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUserAuthenticationRequired(false)
        if (includeAttestation) builder.setAttestationChallenge(challengeBytes)
        if (Build.VERSION.SDK_INT >= 28 && strongBox) builder.setIsStrongBoxBacked(true)
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
            initialize(builder.build())
            generateKeyPair()
        }
        attestationEnabled = includeAttestation
    }

    @Suppress("DEPRECATION")
    private fun securityLevel(entry: KeyStore.PrivateKeyEntry): SigningSecurityLevel = runCatching {
        val factory = KeyFactory.getInstance(entry.privateKey.algorithm, "AndroidKeyStore")
        val info = factory.getKeySpec(entry.privateKey, KeyInfo::class.java)
        if (Build.VERSION.SDK_INT >= 31) {
            when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> SigningSecurityLevel.STRONGBOX
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> SigningSecurityLevel.TRUSTED_ENVIRONMENT
                else -> if (info.isInsideSecureHardware) SigningSecurityLevel.TRUSTED_ENVIRONMENT else SigningSecurityLevel.SOFTWARE
            }
        } else if (info.isInsideSecureHardware) SigningSecurityLevel.TRUSTED_ENVIRONMENT else SigningSecurityLevel.SOFTWARE
    }.getOrDefault(SigningSecurityLevel.UNKNOWN)

    companion object { const val ALGORITHM = "SHA256withECDSA" }
}
