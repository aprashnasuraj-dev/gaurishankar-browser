package com.gaurishankar.pantheon.proofcore

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.gaurishankar.pantheon.proofshield.CanonicalEvidence
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.security.KeyStore
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Cipher boundary kept injectable so journal integrity/replay can be tested on the JVM. */
interface JournalRecordCipher {
    data class Encrypted(val nonce: ByteArray, val ciphertext: ByteArray)
    fun encrypt(plaintext: ByteArray): Encrypted
    fun decrypt(nonce: ByteArray, ciphertext: ByteArray): ByteArray
}

class AndroidKeystoreJournalCipher(
    private val alias: String = "pantheon.proofcore.critical.wal.v1"
) : JournalRecordCipher {
    private val random = SecureRandom()

    override fun encrypt(plaintext: ByteArray): JournalRecordCipher.Encrypted {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(AAD)
        return JournalRecordCipher.Encrypted(nonce, cipher.doFinal(plaintext))
    }

    override fun decrypt(nonce: ByteArray, ciphertext: ByteArray): ByteArray {
        require(nonce.size == NONCE_BYTES) { "invalid WAL nonce length" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(AAD)
        return cipher.doFinal(ciphertext)
    }

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        val AAD = "PantheonProofCoreCriticalWalV1".toByteArray(Charsets.UTF_8)
    }
}

/** Deterministic test cipher; production uses AndroidKeystoreJournalCipher. */
class JcaJournalCipher(secret: ByteArray) : JournalRecordCipher {
    private val key = SecretKeySpec(secret.copyOf(32), "AES")
    private val random = SecureRandom()

    override fun encrypt(plaintext: ByteArray): JournalRecordCipher.Encrypted {
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        cipher.updateAAD(AAD)
        return JournalRecordCipher.Encrypted(nonce, cipher.doFinal(plaintext))
    }

    override fun decrypt(nonce: ByteArray, ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
        cipher.updateAAD(AAD)
        return cipher.doFinal(ciphertext)
    }

    private companion object { val AAD = "PantheonProofCoreCriticalWalV1".toByteArray(Charsets.UTF_8) }
}

data class CriticalEvidenceJournalSnapshot(
    val recoveredEvents: Long,
    val durableAppends: Long,
    val writeFailures: Long,
    val fullRejections: Long,
    val corruptRecords: Long,
    val truncatedBytes: Long,
    val fileBytes: Long
)

/**
 * Encrypted append-only write-ahead log for critical canonical evidence.
 *
 * Each record is independently AES-GCM authenticated and additionally framed with CRC32 so a
 * partial final write is detectable before decryption. The app-private file is process-shared and
 * guarded by an OS file lock. Corrupt/truncated tails are removed at the last valid record; prior
 * records remain recoverable. The journal never silently prunes old evidence.
 */
class CriticalEvidenceJournal(
    private val file: File,
    private val cipher: JournalRecordCipher,
    private val maxFileBytes: Long = 64L * 1024L * 1024L
) {
    private val recoveredEvents = AtomicLong(0L)
    private val durableAppends = AtomicLong(0L)
    private val writeFailures = AtomicLong(0L)
    private val fullRejections = AtomicLong(0L)
    private val corruptRecords = AtomicLong(0L)
    private val truncatedBytes = AtomicLong(0L)

    @Synchronized
    fun append(evidence: CanonicalEvidence): Boolean = runCatching {
        val plaintext = CanonicalEvidenceCodec.encode(evidence)
        require(plaintext.size <= MAX_PLAINTEXT_BYTES) { "critical evidence record exceeds limit" }
        val encrypted = cipher.encrypt(plaintext)
        require(encrypted.nonce.size in 8..32) { "invalid encrypted nonce" }
        require(encrypted.ciphertext.size in 16..MAX_CIPHERTEXT_BYTES) { "invalid encrypted record size" }
        val projected = file.length() + RECORD_FIXED_BYTES + encrypted.nonce.size + encrypted.ciphertext.size
        if (projected > maxFileBytes) {
            fullRejections.incrementAndGet()
            return false
        }
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { raf ->
            raf.channel.lock().use {
                ensureHeader(raf)
                raf.seek(raf.length())
                raf.writeInt(RECORD_MAGIC)
                raf.writeInt(encrypted.nonce.size)
                raf.writeInt(encrypted.ciphertext.size)
                raf.writeLong(evidence.sequence)
                raf.writeLong(evidence.timestampMs)
                raf.writeInt(crc(encrypted.nonce, encrypted.ciphertext))
                raf.write(encrypted.nonce)
                raf.write(encrypted.ciphertext)
                raf.fd.sync()
            }
        }
        durableAppends.incrementAndGet()
        true
    }.getOrElse {
        writeFailures.incrementAndGet()
        false
    }

    @Synchronized
    fun recover(): List<CanonicalEvidence> = runCatching {
        if (!file.exists() || file.length() == 0L) return emptyList()
        val recovered = mutableListOf<CanonicalEvidence>()
        RandomAccessFile(file, "rw").use { raf ->
            raf.channel.lock().use {
                if (!readValidHeader(raf)) {
                    corruptRecords.incrementAndGet()
                    truncatedBytes.addAndGet(raf.length())
                    raf.setLength(0L)
                    writeHeader(raf)
                    return@use
                }
                while (raf.filePointer < raf.length()) {
                    val recordStart = raf.filePointer
                    try {
                        require(raf.readInt() == RECORD_MAGIC) { "invalid WAL record magic" }
                        val nonceSize = raf.readInt().also { require(it in 8..32) { "invalid WAL nonce size" } }
                        val cipherSize = raf.readInt().also { require(it in 16..MAX_CIPHERTEXT_BYTES) { "invalid WAL ciphertext size" } }
                        val declaredSequence = raf.readLong()
                        val declaredTimestamp = raf.readLong()
                        val expectedCrc = raf.readInt()
                        val remaining = raf.length() - raf.filePointer
                        require(remaining >= nonceSize.toLong() + cipherSize.toLong()) { "truncated WAL record" }
                        val nonce = ByteArray(nonceSize).also(raf::readFully)
                        val ciphertext = ByteArray(cipherSize).also(raf::readFully)
                        require(crc(nonce, ciphertext) == expectedCrc) { "WAL record CRC mismatch" }
                        val evidence = CanonicalEvidenceCodec.decode(cipher.decrypt(nonce, ciphertext))
                        require(evidence.sequence == declaredSequence) { "WAL sequence framing mismatch" }
                        require(evidence.timestampMs == declaredTimestamp) { "WAL timestamp framing mismatch" }
                        recovered += evidence
                    } catch (_: EOFException) {
                        truncateCorruptTail(raf, recordStart)
                        break
                    } catch (_: Throwable) {
                        truncateCorruptTail(raf, recordStart)
                        break
                    }
                }
            }
        }
        val ordered = recovered
            .distinctBy { it.sequence to it.sourceEventId }
            .sortedBy { it.sequence }
        recoveredEvents.set(ordered.size.toLong())
        ordered
    }.getOrElse {
        corruptRecords.incrementAndGet()
        emptyList()
    }

    fun snapshot(): CriticalEvidenceJournalSnapshot = CriticalEvidenceJournalSnapshot(
        recoveredEvents = recoveredEvents.get(),
        durableAppends = durableAppends.get(),
        writeFailures = writeFailures.get(),
        fullRejections = fullRejections.get(),
        corruptRecords = corruptRecords.get(),
        truncatedBytes = truncatedBytes.get(),
        fileBytes = file.length().coerceAtLeast(0L)
    )

    private fun truncateCorruptTail(raf: RandomAccessFile, recordStart: Long) {
        val removed = (raf.length() - recordStart).coerceAtLeast(0L)
        corruptRecords.incrementAndGet()
        truncatedBytes.addAndGet(removed)
        raf.setLength(recordStart)
        raf.fd.sync()
    }

    private fun ensureHeader(raf: RandomAccessFile) {
        if (raf.length() == 0L) {
            writeHeader(raf)
            return
        }
        require(readValidHeader(raf)) { "invalid critical evidence WAL header" }
        raf.seek(raf.length())
    }

    private fun readValidHeader(raf: RandomAccessFile): Boolean {
        if (raf.length() < HEADER_BYTES) return false
        raf.seek(0L)
        return runCatching { raf.readInt() == FILE_MAGIC && raf.readInt() == FILE_VERSION }.getOrDefault(false)
    }

    private fun writeHeader(raf: RandomAccessFile) {
        raf.seek(0L)
        raf.writeInt(FILE_MAGIC)
        raf.writeInt(FILE_VERSION)
        raf.fd.sync()
    }

    private fun crc(nonce: ByteArray, ciphertext: ByteArray): Int = CRC32().run {
        update(nonce)
        update(ciphertext)
        value.toInt()
    }

    companion object {
        fun forApplication(context: Context): CriticalEvidenceJournal = CriticalEvidenceJournal(
            file = File(context.noBackupFilesDir, "proofcore/critical-evidence-v1.wal"),
            cipher = AndroidKeystoreJournalCipher()
        )

        private const val FILE_MAGIC = 0x5057414C // PWAL
        private const val FILE_VERSION = 1
        private const val RECORD_MAGIC = 0x50575231 // PWR1
        private const val HEADER_BYTES = 8L
        private const val RECORD_FIXED_BYTES = 4L + 4L + 4L + 8L + 8L + 4L
        private const val MAX_PLAINTEXT_BYTES = 1_000_000
        private const val MAX_CIPHERTEXT_BYTES = 1_100_000
    }
}
