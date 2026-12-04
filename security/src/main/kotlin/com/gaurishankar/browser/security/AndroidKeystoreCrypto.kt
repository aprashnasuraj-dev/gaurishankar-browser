package com.gaurishankar.browser.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class AndroidKeystoreKeyProvider(
    private val namespace: String = "gaurishankar.browser",
) : KeyProvider {
    private val keyStore: KeyStore
        get() = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    @Synchronized
    override fun getOrCreateKeyAlias(purpose: String): String {
        val alias = aliasFor(purpose)
        if (keyStore.containsAlias(alias)) return alias
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        generator.generateKey()
        return alias
    }

    @Synchronized
    override fun deleteKey(alias: String): Boolean {
        if (!alias.startsWith("$namespace.")) return false
        val store = keyStore
        if (!store.containsAlias(alias)) return false
        store.deleteEntry(alias)
        return true
    }

    private fun aliasFor(purpose: String): String {
        val normalized = purpose.trim().lowercase()
            .replace(Regex("[^a-z0-9._-]+"), "-")
            .trim('-')
        require(normalized.isNotBlank()) { "Key purpose must contain a stable non-secret identifier" }
        require(normalized.length <= 80) { "Key purpose too long" }
        return "$namespace.$normalized"
    }

    companion object { private const val ANDROID_KEYSTORE = "AndroidKeyStore" }
}

class AndroidKeystoreAesGcm : AuthenticatedEncryption {
    override fun encrypt(keyAlias: String, plaintext: ByteArray, associatedData: ByteArray): EncryptedPayload {
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey(keyAlias))
        if (associatedData.isNotEmpty()) cipher.updateAAD(associatedData)
        val ciphertext = cipher.doFinal(plaintext)
        return EncryptedPayload(
            algorithm = ALGORITHM,
            keyAlias = keyAlias,
            nonce = cipher.iv.copyOf(),
            ciphertext = ciphertext,
            associatedData = associatedData.copyOf(),
        )
    }

    override fun decrypt(payload: EncryptedPayload): ByteArray {
        require(payload.algorithm == ALGORITHM) { "Unsupported encrypted payload algorithm" }
        require(payload.nonce.size in 12..16) { "Invalid GCM nonce length" }
        require(payload.ciphertext.size >= TAG_BITS / 8) { "Ciphertext is shorter than the GCM authentication tag" }
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(payload.keyAlias), GCMParameterSpec(TAG_BITS, payload.nonce))
        if (payload.associatedData.isNotEmpty()) cipher.updateAAD(payload.associatedData)
        return cipher.doFinal(payload.ciphertext)
    }

    private fun secretKey(alias: String): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return (store.getKey(alias, null) as? SecretKey)
            ?: throw IllegalStateException("Android Keystore key not found for alias: $alias")
    }

    companion object {
        const val ALGORITHM = "AES/GCM/NoPadding"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TAG_BITS = 128
    }
}
