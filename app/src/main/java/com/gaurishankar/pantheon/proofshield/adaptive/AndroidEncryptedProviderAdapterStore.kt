package com.gaurishankar.pantheon.proofshield.adaptive

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Atomic app-private persistence encrypted with an Android Keystore AES-GCM key. */
class AndroidEncryptedProviderAdapterStore(context: Context) : ProviderAdapterStore {
    private val appContext = context.applicationContext
    private val file = File(appContext.filesDir, FILE_NAME)
    private val temporary = File(appContext.filesDir, "$FILE_NAME.tmp")

    override fun load(): Result<List<LearnedProviderAdapter>> = runCatching {
        if (!file.isFile) return@runCatching emptyList()
        ProviderAdapterCodec.decode(decrypt(file))
    }

    override fun save(adapters: List<LearnedProviderAdapter>): Result<Unit> = runCatching {
        val encrypted = encrypt(ProviderAdapterCodec.encode(adapters))
        appContext.filesDir.mkdirs()
        FileOutputStream(temporary, false).use { output ->
            output.write(encrypted)
            output.fd.sync()
        }
        if (file.exists() && !file.delete()) error("could not replace prior provider adapter registry")
        if (!temporary.renameTo(file)) error("atomic provider adapter registry rename failed")
    }

    override fun clear(): Result<Unit> = runCatching {
        if (temporary.exists() && !temporary.delete()) error("temporary provider adapter registry could not be deleted")
        if (file.exists() && !file.delete()) error("provider adapter registry could not be deleted")
    }

    private fun encrypt(clear: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(AAD)
        val ciphertext = cipher.doFinal(clear)
        val iv = cipher.iv
        return java.io.ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { out ->
                out.writeInt(FILE_MAGIC)
                out.writeInt(FILE_VERSION)
                out.writeInt(iv.size)
                out.write(iv)
                out.writeInt(ciphertext.size)
                out.write(ciphertext)
            }
            bytes.toByteArray()
        }
    }

    private fun decrypt(source: File): ByteArray = DataInputStream(FileInputStream(source)).use { input ->
        require(input.readInt() == FILE_MAGIC) { "encrypted provider adapter file magic mismatch" }
        require(input.readInt() == FILE_VERSION) { "unsupported encrypted provider adapter file version" }
        val ivSize = input.readInt()
        require(ivSize in 12..32) { "invalid provider adapter IV" }
        val iv = ByteArray(ivSize).also(input::readFully)
        val cipherSize = input.readInt()
        require(cipherSize in 16..MAX_ENCRYPTED_BYTES) { "invalid provider adapter ciphertext size" }
        val ciphertext = ByteArray(cipherSize).also(input::readFully)
        require(input.read() == -1) { "unexpected provider adapter file tail" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        cipher.updateAAD(AAD)
        cipher.doFinal(ciphertext)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val FILE_NAME = "provider-adapters-v1.enc"
        const val KEY_ALIAS = "pantheon_provider_adapter_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val FILE_MAGIC = 0x50534531 // PSE1
        const val FILE_VERSION = 1
        const val MAX_ENCRYPTED_BYTES = 4 * 1024 * 1024
        val AAD = "Pantheon.ProofShield.ProviderAdapters.v1".toByteArray(Charsets.UTF_8)
    }
}
