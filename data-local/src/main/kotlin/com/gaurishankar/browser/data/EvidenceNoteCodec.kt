package com.gaurishankar.browser.data

import com.gaurishankar.browser.model.AnchorStatus
import com.gaurishankar.browser.model.EvidenceNote
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Bounded binary codec used before authenticated encryption of evidence-note content. */
internal object EvidenceNoteCodec {
    fun encode(note: EvidenceNote): ByteArray {
        require(note.id.matches(ID_PATTERN)) { "Invalid evidence-note identifier" }
        require(note.schemaVersion >= 1) { "Invalid evidence-note schema version" }
        require(note.tags.size <= MAX_TAGS) { "Too many evidence-note tags" }
        return ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(FORMAT_VERSION)
                writeString(out, note.id, MAX_ID_BYTES)
                writeString(out, note.canonicalUrl, MAX_URL_BYTES)
                writeNullableString(out, note.pageTitle, MAX_TEXT_BYTES)
                out.writeLong(note.accessedAtEpochMs)
                writeNullableString(out, note.exactQuote, MAX_BODY_BYTES)
                writeNullableString(out, note.prefix, MAX_TEXT_BYTES)
                writeNullableString(out, note.suffix, MAX_TEXT_BYTES)
                writeNullableString(out, note.textFragment, MAX_TEXT_BYTES)
                writeNullableString(out, note.selector, MAX_TEXT_BYTES)
                writeString(out, note.body, MAX_BODY_BYTES)
                out.writeInt(note.tags.size)
                note.tags.sorted().forEach { writeString(out, it, MAX_TAG_BYTES) }
                writeNullableString(out, note.snapshotId, MAX_ID_BYTES)
                writeNullableString(out, note.voiceTranscript, MAX_BODY_BYTES)
                writeString(out, note.anchorStatus.name, MAX_ENUM_BYTES)
                writeNullableString(out, note.spaceId, MAX_ID_BYTES)
                out.writeInt(note.schemaVersion)
            }
            bytes.toByteArray().also { require(it.size <= MAX_ENCODED_BYTES) { "Evidence note exceeds storage limit" } }
        }
    }

    fun decode(encoded: ByteArray, expectedId: String): EvidenceNote {
        require(expectedId.matches(ID_PATTERN)) { "Invalid evidence-note identifier" }
        require(encoded.size <= MAX_ENCODED_BYTES) { "Evidence note exceeds storage limit" }
        return DataInputStream(ByteArrayInputStream(encoded)).use { input ->
            require(input.readInt() == MAGIC) { "Unsupported evidence-note payload" }
            require(input.readInt() == FORMAT_VERSION) { "Unsupported evidence-note format version" }
            val id = readString(input, MAX_ID_BYTES)
            require(id == expectedId) { "Evidence-note identity mismatch" }
            val canonicalUrl = readString(input, MAX_URL_BYTES)
            val pageTitle = readNullableString(input, MAX_TEXT_BYTES)
            val accessedAt = input.readLong()
            val exactQuote = readNullableString(input, MAX_BODY_BYTES)
            val prefix = readNullableString(input, MAX_TEXT_BYTES)
            val suffix = readNullableString(input, MAX_TEXT_BYTES)
            val textFragment = readNullableString(input, MAX_TEXT_BYTES)
            val selector = readNullableString(input, MAX_TEXT_BYTES)
            val body = readString(input, MAX_BODY_BYTES)
            val tagCount = input.readInt()
            require(tagCount in 0..MAX_TAGS) { "Invalid evidence-note tag count" }
            val tags = linkedSetOf<String>()
            repeat(tagCount) { tags += readString(input, MAX_TAG_BYTES) }
            val snapshotId = readNullableString(input, MAX_ID_BYTES)
            val voiceTranscript = readNullableString(input, MAX_BODY_BYTES)
            val anchorStatus = runCatching { AnchorStatus.valueOf(readString(input, MAX_ENUM_BYTES)) }
                .getOrElse { throw IllegalArgumentException("Invalid evidence-note anchor status", it) }
            val spaceId = readNullableString(input, MAX_ID_BYTES)
            val schemaVersion = input.readInt()
            require(schemaVersion >= 1) { "Invalid evidence-note schema version" }
            require(input.available() == 0) { "Unexpected trailing evidence-note data" }
            EvidenceNote(
                id = id,
                canonicalUrl = canonicalUrl,
                pageTitle = pageTitle,
                accessedAtEpochMs = accessedAt,
                exactQuote = exactQuote,
                prefix = prefix,
                suffix = suffix,
                textFragment = textFragment,
                selector = selector,
                body = body,
                tags = tags,
                snapshotId = snapshotId,
                voiceTranscript = voiceTranscript,
                anchorStatus = anchorStatus,
                spaceId = spaceId,
                schemaVersion = schemaVersion,
            )
        }
    }

    private fun writeNullableString(out: DataOutputStream, value: String?, maxBytes: Int) {
        out.writeBoolean(value != null)
        if (value != null) writeString(out, value, maxBytes)
    }

    private fun readNullableString(input: DataInputStream, maxBytes: Int): String? =
        if (input.readBoolean()) readString(input, maxBytes) else null

    private fun writeString(out: DataOutputStream, value: String, maxBytes: Int) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        require(bytes.size <= maxBytes) { "Evidence-note field exceeds storage limit" }
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun readString(input: DataInputStream, maxBytes: Int): String {
        val size = input.readInt()
        require(size in 0..maxBytes) { "Invalid evidence-note field size" }
        val bytes = ByteArray(size)
        input.readFully(bytes)
        return bytes.toString(Charsets.UTF_8)
    }

    private const val MAGIC = 0x474E4F54 // GNOT
    private const val FORMAT_VERSION = 1
    private const val MAX_ID_BYTES = 512
    private const val MAX_ENUM_BYTES = 128
    private const val MAX_URL_BYTES = 64 * 1024
    private const val MAX_TEXT_BYTES = 1024 * 1024
    private const val MAX_BODY_BYTES = 8 * 1024 * 1024
    private const val MAX_TAG_BYTES = 4096
    private const val MAX_TAGS = 1024
    private const val MAX_ENCODED_BYTES = 16 * 1024 * 1024
    private val ID_PATTERN = Regex("[A-Za-z0-9._-]{1,128}")
}
