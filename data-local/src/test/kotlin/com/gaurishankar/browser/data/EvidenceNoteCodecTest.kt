package com.gaurishankar.browser.data

import com.gaurishankar.browser.model.AnchorStatus
import com.gaurishankar.browser.model.EvidenceNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class EvidenceNoteCodecTest {
    private val note = EvidenceNote(
        id = "note-1",
        canonicalUrl = "https://example.test/article",
        pageTitle = "Example",
        accessedAtEpochMs = 1_700_000_000_000,
        exactQuote = "quoted text",
        prefix = "before",
        suffix = "after",
        textFragment = "quoted%20text",
        selector = "article p:nth-child(2)",
        body = "research body",
        tags = linkedSetOf("alpha", "beta"),
        snapshotId = "snapshot-1",
        voiceTranscript = "voice memo",
        anchorStatus = AnchorStatus.QUOTE_RESOLVED,
        spaceId = "space-1",
        schemaVersion = 1,
    )

    @Test fun roundTripsAllEvidenceFields() {
        val decoded = EvidenceNoteCodec.decode(EvidenceNoteCodec.encode(note), note.id)
        assertEquals(note, decoded)
    }

    @Test fun bindsPayloadToExpectedIdentity() {
        val encoded = EvidenceNoteCodec.encode(note)
        assertThrows(IllegalArgumentException::class.java) {
            EvidenceNoteCodec.decode(encoded, "different-note")
        }
    }

    @Test fun rejectsTrailingPayloadData() {
        val encoded = EvidenceNoteCodec.encode(note) + byteArrayOf(1)
        assertThrows(IllegalArgumentException::class.java) {
            EvidenceNoteCodec.decode(encoded, note.id)
        }
    }

    @Test fun rejectsUnsafeIdentifier() {
        assertThrows(IllegalArgumentException::class.java) {
            EvidenceNoteCodec.encode(note.copy(id = "../escape"))
        }
    }
}
