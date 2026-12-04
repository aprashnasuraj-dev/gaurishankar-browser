package com.gaurishankar.browser.ocr

data class OcrTextResult(
    val text: String,
    val languageTags: Set<String>,
    val confidence: Float?,
)

interface OcrEngine {
    /** Implementations must be on-device for the baseline product. */
    fun recognize(imageBytes: ByteArray): OcrTextResult
}
