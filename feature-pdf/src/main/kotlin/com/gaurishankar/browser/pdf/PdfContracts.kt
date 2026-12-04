package com.gaurishankar.browser.pdf

data class PdfEvidenceAnchor(
    val documentId: String,
    val pageNumber: Int,
    val exactText: String?,
    val capturedAtEpochMs: Long,
) {
    init { require(pageNumber >= 1) }
}

data class PdfIntegrityRecord(
    val documentId: String,
    val sha256: String,
    val firstSeenAtEpochMs: Long,
)
