package com.gaurishankar.browser.accessibility

data class ReaderPreferences(
    val textScale: Float = 1f,
    val highContrast: Boolean = false,
    val increasedLineSpacing: Boolean = false,
    val readingRuler: Boolean = false,
) {
    init { require(textScale in 0.5f..3.0f) }
}
