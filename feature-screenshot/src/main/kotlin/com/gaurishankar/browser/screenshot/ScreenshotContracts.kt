package com.gaurishankar.browser.screenshot

data class ScreenshotProvenance(
    val sourceUrl: String,
    val pageTitle: String?,
    val capturedAtEpochMs: Long,
    val pageStateSha256: String?,
    val elementSelector: String? = null,
)
