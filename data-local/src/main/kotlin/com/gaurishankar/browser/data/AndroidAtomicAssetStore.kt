package com.gaurishankar.browser.data

import android.content.Context
import com.gaurishankar.browser.security.AuthenticatedEncryption
import com.gaurishankar.browser.security.EncryptedPayload
import com.gaurishankar.browser.security.KeyProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

class AndroidAtomicAssetStore(
    context: Context,
    private val keyProvider: KeyProvider,
    private val encryption: AuthenticatedEncryption,
) : AtomicAssetStore {
    private val root = context.applicationContext.filesDir.resolve("gaurishankar-assets").apply { mkdirs() }

    override fun writeAtomic(id: String, content: ByteArray, sensitive: Boolean): StoredAssetRef {
        require(id.matches(Regex("[A-Za-z0-9._-]{1,128}")))
        val destination = root.resolve("$id.bin")
        val tmp = root.resolve(".$id.${System.nanoTime()}.tmp")
        val stored = if (sensitive) encodeEncrypted(id, content) else content.copyOf()
        try {
            FileOutputStream(tmp).use { output ->
                output.write(stored)
                output.fd.sync()
            }
            Files.move(tmp.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
        return StoredAssetRef(
            id = id,
            relativePath = "assets/$id.bin",
            sha256 = sha256(stored),
            bytes = stored.size.toLong(),
            encrypted = sensitive,
        )
    }

    override fun read(ref: StoredAssetRef): ByteArray {
        val file = root.resolve("${ref.id}.bin")
        require(file.isFile) { "Stored asset missing" }
        val stored = file.readBytes()
        require(stored.size.toLong() == ref.bytes) { "Stored asset size mismatch" }
        require(sha256(stored) == ref.sha256) { "Stored asset integrity mismatch" }
        return if (ref.encrypted) decodeEncrypted(ref.id, stored) else stored
    }

    override fun delete(ref: StoredAssetRef): Boolean = root.resolve("${ref.id}.bin").delete()

    private fun encodeEncrypted(id: String, plaintext: ByteArray): ByteArray {
        val alias = keyProvider.getOrCreateKeyAlias("asset-$id")
        val aad = id.toByteArray(Charsets.UTF_8)
        val payload = encryption.encrypt(alias, plaintext, aad)
        return ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { out ->
                out.writeInt(MAGIC)
                out.writeUTF(payload.algorithm)
                out.writeUTF(payload.keyAlias)
                out.writeInt(payload.nonce.size)
                out.write(payload.nonce)
                out.writeInt(payload.ciphertext.size)
                out.write(payload.ciphertext)
            }
            bytes.toByteArray()
        }
    }

    private fun decodeEncrypted(id: String, encoded: ByteArray): ByteArray =
        DataInputStream(ByteArrayInputStream(encoded)).use { input ->
            require(input.readInt() == MAGIC) { "Unsupported encrypted asset format" }
            val algorithm = input.readUTF()
            val alias = input.readUTF()
            val nonceSize = input.readInt()
            require(nonceSize in 12..32) { "Invalid nonce size" }
            val nonce = ByteArray(nonceSize).also(input::readFully)
            val ciphertextSize = input.readInt()
            require(ciphertextSize in 1..MAX_ASSET_BYTES) { "Invalid ciphertext size" }
            val ciphertext = ByteArray(ciphertextSize).also(input::readFully)
            require(input.available() == 0) { "Unexpected trailing encrypted asset data" }
            encryption.decrypt(
                EncryptedPayload(
                    algorithm = algorithm,
                    keyAlias = alias,
                    nonce = nonce,
                    ciphertext = ciphertext,
                    associatedData = id.toByteArray(Charsets.UTF_8),
                )
            )
        }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        private const val MAGIC = 0x47534131 // GSA1
        private const val MAX_ASSET_BYTES = 512 * 1024 * 1024
    }
}
