package com.gaurishankar.pantheon.proofcore

import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

object ProofBundle {
    private const val ENTRY_MAGIC = 0x50534531 // PSE1
    private const val MAX_EVENTS = 1_000_000
    private const val MAX_FIELD_BYTES = 4_000_000
    private const val MAX_MANIFEST_BYTES = 8_000_000

    fun write(
        path: Path,
        entries: List<ChainedEvidence>,
        checkpoint: SignedCheckpoint,
        coverageManifest: ProofCoverageManifest? = null
    ) {
        Files.createDirectories(path.toAbsolutePath().parent)
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            zip.putNextEntry(ZipEntry("events.bin"))
            DataOutputStream(zip).let { out ->
                out.writeInt(ENTRY_MAGIC)
                out.writeInt(entries.size)
                entries.forEach { entry ->
                    out.writeLong(entry.chainIndex)
                    out.writeSized(ProofCrypto.unhex(entry.previousHash))
                    out.writeSized(ProofCrypto.unhex(entry.eventHash))
                    out.writeSized(CanonicalEvidenceCodec.encode(entry.evidence))
                }
                out.flush()
            }
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("checkpoint.bin"))
            zip.write(CheckpointCodec.encode(checkpoint))
            zip.closeEntry()

            coverageManifest?.let { manifest ->
                zip.putNextEntry(ZipEntry("coverage_manifest.bin"))
                zip.write(ProofCoverageManifestCodec.encode(manifest))
                zip.closeEntry()
            }

            zip.putNextEntry(ZipEntry("README.txt"))
            zip.write(
                "Pantheon ProofCore sanitized evidence bundle v2\n".toByteArray() +
                    "The signed checkpoint binds coverage_manifest.bin by SHA-256.\n".toByteArray() +
                    "A valid signature proves integrity, not evidence completeness or game fairness.\n".toByteArray() +
                    "No cookies, credentials, or raw response bodies are included.\n".toByteArray()
            )
            zip.closeEntry()
        }
    }

    /** Reads the v2 coverage manifest when present while retaining v1 compatibility. */
    fun readContents(path: Path): ProofBundleContents = ZipFile(path.toFile()).use { zip ->
        val eventEntry = zip.getEntry("events.bin") ?: error("events.bin missing")
        val entries = DataInputStream(zip.getInputStream(eventEntry).buffered()).use { input ->
            require(input.readInt() == ENTRY_MAGIC) { "invalid evidence magic" }
            val count = input.readInt().also { require(it in 0..MAX_EVENTS) { "invalid evidence count: $it" } }
            List(count) {
                val index = input.readLong()
                val previous = ProofCrypto.hex(input.readSized())
                val hash = ProofCrypto.hex(input.readSized())
                val evidence = CanonicalEvidenceCodec.decode(input.readSized())
                ChainedEvidence(index, previous, hash, evidence)
            }
        }

        val checkpointEntry = zip.getEntry("checkpoint.bin") ?: error("checkpoint.bin missing")
        val checkpointBytes = zip.getInputStream(checkpointEntry).use { it.readBytesBounded(MAX_FIELD_BYTES) }
        val checkpoint = CheckpointCodec.decode(checkpointBytes)

        val manifestEntry = zip.getEntry("coverage_manifest.bin")
        val manifestBytes = manifestEntry?.let { entry ->
            zip.getInputStream(entry).use { it.readBytesBounded(MAX_MANIFEST_BYTES) }
        }
        val manifest = manifestBytes?.let(ProofCoverageManifestCodec::decode)

        ProofBundleContents(entries, checkpoint, manifest, manifestBytes)
    }

    /** Legacy API retained for callers that only need events and the checkpoint. */
    fun read(path: Path): Pair<List<ChainedEvidence>, SignedCheckpoint> = readContents(path).let {
        it.entries to it.signedCheckpoint
    }

    private fun DataOutputStream.writeSized(value: ByteArray) {
        writeInt(value.size)
        write(value)
    }

    private fun DataInputStream.readSized(): ByteArray {
        val size = readInt()
        require(size in 0..MAX_FIELD_BYTES) { "invalid evidence field size: $size" }
        return ByteArray(size).also(::readFully)
    }

    private fun java.io.InputStream.readBytesBounded(maxBytes: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            total += read
            require(total <= maxBytes) { "proof bundle entry exceeds $maxBytes bytes" }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }
}
