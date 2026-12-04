package com.gaurishankar.browser.utility

import com.gaurishankar.browser.model.ClipboardEntry
import com.gaurishankar.browser.model.FormFillTemplate

data class ReadingEstimate(val minutes: Int, val estimatedBytes: Long?)
data class ConversionRate(val from: String, val to: String, val multiplier: Double, val updatedAtEpochMs: Long)

interface UtilityStore {
    fun templates(): List<FormFillTemplate>
    fun putTemplate(template: FormFillTemplate)
    fun clipboardEntries(): List<ClipboardEntry>
    fun clearClipboardHistory()
}
