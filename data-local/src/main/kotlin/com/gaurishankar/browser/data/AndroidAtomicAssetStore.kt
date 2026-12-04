package com.gaurishankar.browser.data

import android.content.Context
import com.gaurishankar.browser.security.AuthenticatedEncryption
import com.gaurishankar.browser.security.EncryptedPayload
import com.gaurishankar.browser.security.KeyProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

class AndroidAtomicAssetStore(
    context: Context,
    private val keyProvider: KeyProvider,
    private val encryption: AuthenticatedEncryption,
) : AtomicAssetStore {
    private val root = context.applicationContext.filesDir.resolve(STORE_DIRECTORY).also { directory ->
        require(directory.isDirectory || directory.mkdirs()) { "Unable to create app-owned asset store" }
    }

    override fun writeAtomic(id: String, content: ByteArray, sensitive: Boolean): StoredAssetRef {
        requireValidId(id)
        require(content.size <= MAX_PLAINTEXT_BYTES) { "Asset exceeds storage limit" }
        val destination = fileFor(id)
        val tmp = root.resolve(".$id.${System.nanoTime()}.tmp")
        val stored = if (sensitive) encodeEncrypted(id, content) else content.copyOf()
        require(stored.size <= MAX_STORED_BYTES) { "Encoded asset exceeds storage limit" }
        try {
            FileOutputStream(tmp).use { output ->
                output.write(stored)
                output.fd.sync()
            }
            Files.move(
                tmp.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            if (tmp.exists()) tmp.delete()
        }
        return StoredAssetRef(
            id = id,
            relativePath = "$STORE_DIRECTORY/$id.bin",
            sha256 = sha256(stored),
            bytes = stored.size.toLong(),
            encrypted = sensitive,
        )
    }

    override fun read(ref: StoredAssetRef): ByteArray {
        validateRef(ref)
        val file = fileFor(ref.id)
        require(file.isFile) { "Stored asset missing" }
        require(file.length() == ref.bytes) { "Stored asset size mismatch" }
        require(file.length() <= MAX_STORED_BYTES.toLong()) { "Stored asset exceeds storage limit" }
        val stored = file.readBytes()
        require(sha256(stored) == ref.sha256) { "Stored asset integrity mismatch" }
        return if (ref.encrypted) decodeEncrypted(ref.id, stored) else stored
    }

    override fun delete(ref: StoredAssetRef): Boolean {
        validateRef(ref)
        return fileFor(ref.id).delete()
    }

    private fun validateRef(ref: StoredAssetRef) {
        requireValidId(ref.id)
        require(ref.relativePath == "$STORE_DIRECTORY/${ref.id}.bin") { "Stored asset path mismatch" }
        require(ref.bytes in 0..MAX_STORED_BYTES.toLong()) { "Stored asset size out of range" }
    }

    private fun fileFor(id: String): File {
        requireValidId(id)
        return root.resolve("$id.bin")
    }

    private fun requireValidId(id: String) {
        require(ID_PATTERN.matches(id)) { "Invalid asset identifier" }
    }

    private fun encodeEncrypted(id: String, plaintext: ByteArray): ByteArray {
        val alias = keyProvider.getOrCreateKeyAlias(ASSET_KEY_PURPOSE)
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
            require(alias == keyProvider.getOrCreateKeyAlias(ASSET_KEY_PURPOSE)) { "Unexpected asset key alias" }
            val nonceSize = input.readInt()
            require(nonceSize in 12..32) { "Invalid nonce size" }
            val nonce = ByteArray(nonceSize).also(input::readFully)
            val ciphertextSize = input.readInt()
            require(ciphertextSize in GCM_TAG_BYTES..MAX_CIPHERTEXT_BYTES) { "Invalid ciphertext size" }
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
        private const val STORE_DIRECTORY = "gaurishankar-assets"
        private const val ASSET_KEY_PURPOSE = "asset-store-v1"
        private const val GCM_TAG_BYTES = 16
        private const val MAX_PLAINTEXT_BYTES = 512 * 1024 * 1024
        private const val MAX_CIPHERTEXT_BYTES = MAX_PLAINTEXT_BYTES + GCM_TAG_BYTES
        private const val MAX_STORED_BYTES = MAX_CIPHERTEXT_BYTES + 4096
        private val ID_PATTERN = Regex("[A-Za-z0-9._-]{1,128}")
    }
}
