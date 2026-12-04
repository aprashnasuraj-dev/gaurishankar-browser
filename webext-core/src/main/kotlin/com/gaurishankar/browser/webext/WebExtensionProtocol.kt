package com.gaurishankar.browser.webext

/** Page content is untrusted. Native callers validate every envelope before use. */
enum class WebExtensionMessageType { NAVIGATION_TIMING, RESOURCE_TIMING, SELECTION, OCR_TEXT }

data class WebExtensionEnvelope(
    val version: Int,
    val type: WebExtensionMessageType,
    val tabId: String,
    val navigationId: String,
    val payload: Map<String, Any?>,
)

sealed interface ValidationResult {
    data object Valid : ValidationResult
    data class Invalid(val reason: String) : ValidationResult
}

object WebExtensionProtocol {
    const val CURRENT_VERSION = 1
    const val MAX_TEXT_CHARS = 200_000
    const val MAX_RESOURCE_COUNT = 10_000
    const val MAX_DURATION_MS = 24L * 60 * 60 * 1000
    const val MAX_TRANSFER_BYTES = 2L * 1024 * 1024 * 1024

    fun validate(envelope: WebExtensionEnvelope, expectedTabId: String, expectedNavigationId: String): ValidationResult {
        if (envelope.version != CURRENT_VERSION) return ValidationResult.Invalid("unsupported version")
        if (envelope.tabId.isBlank() || envelope.navigationId.isBlank()) return ValidationResult.Invalid("blank identity")
        if (envelope.tabId != expectedTabId) return ValidationResult.Invalid("tab mismatch")
        if (envelope.navigationId != expectedNavigationId) return ValidationResult.Invalid("navigation mismatch")
        return when (envelope.type) {
            WebExtensionMessageType.NAVIGATION_TIMING -> validateTiming(envelope.payload)
            WebExtensionMessageType.RESOURCE_TIMING -> validateResources(envelope.payload)
            WebExtensionMessageType.SELECTION, WebExtensionMessageType.OCR_TEXT -> validateText(envelope.payload)
        }
    }

    private fun validateTiming(payload: Map<String, Any?>): ValidationResult {
        for (name in listOf("navigationMs", "ttfbMs", "longTaskMs")) {
            val raw = payload[name] ?: continue
            val value = (raw as? Number)?.toLong() ?: return ValidationResult.Invalid("$name is not numeric")
            if (value !in 0..MAX_DURATION_MS) return ValidationResult.Invalid("$name out of range")
        }
        return ValidationResult.Valid
    }

    private fun validateResources(payload: Map<String, Any?>): ValidationResult {
        val count = (payload["resourceCount"] as? Number)?.toInt()
            ?: return ValidationResult.Invalid("resourceCount missing")
        if (count !in 0..MAX_RESOURCE_COUNT) return ValidationResult.Invalid("resourceCount out of range")
        val transferBytes = (payload["transferBytes"] as? Number)?.toLong()
        if (transferBytes != null && transferBytes !in 0..MAX_TRANSFER_BYTES) {
            return ValidationResult.Invalid("transferBytes out of range")
        }
        return ValidationResult.Valid
    }

    private fun validateText(payload: Map<String, Any?>): ValidationResult {
        val text = payload["text"] as? String ?: return ValidationResult.Invalid("text missing")
        return if (text.length <= MAX_TEXT_CHARS) ValidationResult.Valid else ValidationResult.Invalid("text too large")
    }
}
