package com.gaurishankar.browser.notes

import com.gaurishankar.browser.model.AnchorStatus
import com.gaurishankar.browser.model.EvidenceNote

data class AnchorCandidate(
    val exactQuote: String?,
    val textFragment: String?,
    val selector: String?,
)

data class AnchorResolution(
    val status: AnchorStatus,
    val resolvedText: String? = null,
)

interface EvidenceNoteRepository {
    fun get(id: String): EvidenceNote?
    fun list(spaceId: String? = null): List<EvidenceNote>
    fun put(note: EvidenceNote)
    fun delete(id: String): Boolean
}

/** Implementations must resolve in quote -> text fragment -> selector order and never silently relocate. */
interface AnchorResolver {
    fun resolve(candidate: AnchorCandidate, documentText: String): AnchorResolution
}
