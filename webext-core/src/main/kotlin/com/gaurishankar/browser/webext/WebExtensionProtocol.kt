package com.gaurishankar.browser.webext

import java.math.BigDecimal
import java.math.BigInteger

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

internal fun Number.toExactLongOrNull(): Long? = when (this) {
    is Byte, is Short, is Int, is Long -> toLong()
    is Float -> {
        val value = toDouble()
        if (value.isFinite() && value >= Long.MIN_VALUE.toDouble() && value <= Long.MAX_VALUE.toDouble()) {
            val long = value.toLong()
            long.takeIf { long.toDouble() == value }
        } else null
    }
    is Double -> {
        if (isFinite() && this >= Long.MIN_VALUE.toDouble() && this <= Long.MAX_VALUE.toDouble()) {
            val long = toLong()
            long.takeIf { long.toDouble() == this }
        } else null
    }
    is BigInteger -> runCatching { longValueExact() }.getOrNull()
    is BigDecimal -> runCatching { longValueExact() }.getOrNull()
    else -> null
}

object WebExtensionProtocol {
    const val CURRENT_VERSION = 1
    const val MAX_ID_CHARS = 256
    const val MAX_TEXT_CHARS = 200_000
    const val MAX_RESOURCE_COUNT = 10_000
    const val MAX_DURATION_MS = 24L * 60 * 60 * 1000
    const val MAX_TRANSFER_BYTES = 2L * 1024 * 1024 * 1024

    fun validate(envelope: WebExtensionEnvelope, expectedTabId: String, expectedNavigationId: String): ValidationResult {
        if (envelope.version != CURRENT_VERSION) return ValidationResult.Invalid("unsupported version")
        if (envelope.tabId.isBlank() || envelope.navigationId.isBlank()) return ValidationResult.Invalid("blank identity")
        if (envelope.tabId.length > MAX_ID_CHARS || envelope.navigationId.length > MAX_ID_CHARS) {
            return ValidationResult.Invalid("identity too large")
        }
        if (expectedTabId.length > MAX_ID_CHARS || expectedNavigationId.length > MAX_ID_CHARS) {
            return ValidationResult.Invalid("expected identity too large")
        }
        if (envelope.tabId != expectedTabId) return ValidationResult.Invalid("tab mismatch")
        if (envelope.navigationId != expectedNavigationId) return ValidationResult.Invalid("navigation mismatch")
        return when (envelope.type) {
            WebExtensionMessageType.NAVIGATION_TIMING -> validateTiming(envelope.payload)
            WebExtensionMessageType.RESOURCE_TIMING -> validateResources(envelope.payload)
            WebExtensionMessageType.SELECTION, WebExtensionMessageType.OCR_TEXT -> validateText(envelope.payload)
        }
    }

    private fun validateTiming(payload: Map<String, Any?>): ValidationResult {
        val unexpected = payload.keys - TIMING_KEYS
        if (unexpected.isNotEmpty()) return ValidationResult.Invalid("unexpected timing fields")

        val navigationMs = (payload["navigationMs"] as? Number)?.toExactLongOrNull()
            ?: return ValidationResult.Invalid("navigationMs missing or not integral")
        if (navigationMs !in 0..MAX_DURATION_MS) return ValidationResult.Invalid("navigationMs out of range")

        val ttfbMs = payload["ttfbMs"]?.let { raw ->
            (raw as? Number)?.toExactLongOrNull()
                ?: return ValidationResult.Invalid("ttfbMs is not integral")
        }
        if (ttfbMs != null && ttfbMs !in 0..MAX_DURATION_MS) return ValidationResult.Invalid("ttfbMs out of range")
        if (ttfbMs != null && ttfbMs > navigationMs) return ValidationResult.Invalid("ttfbMs exceeds navigationMs")

        val longTaskMs = payload["longTaskMs"]?.let { raw ->
            (raw as? Number)?.toExactLongOrNull()
                ?: return ValidationResult.Invalid("longTaskMs is not integral")
        }
        if (longTaskMs != null && longTaskMs !in 0..MAX_DURATION_MS) {
            return ValidationResult.Invalid("longTaskMs out of range")
        }
        return ValidationResult.Valid
    }

    private fun validateResources(payload: Map<String, Any?>): ValidationResult {
        val unexpected = payload.keys - RESOURCE_KEYS
        if (unexpected.isNotEmpty()) return ValidationResult.Invalid("unexpected resource fields")

        val count = (payload["resourceCount"] as? Number)?.toExactLongOrNull()
            ?: return ValidationResult.Invalid("resourceCount missing or not integral")
        if (count !in 0L..MAX_RESOURCE_COUNT.toLong()) return ValidationResult.Invalid("resourceCount out of range")

        val transferBytes = payload["transferBytes"]?.let { raw ->
            (raw as? Number)?.toExactLongOrNull()
                ?: return ValidationResult.Invalid("transferBytes is not integral")
        }
        if (transferBytes != null && transferBytes !in 0..MAX_TRANSFER_BYTES) {
            return ValidationResult.Invalid("transferBytes out of range")
        }
        return ValidationResult.Valid
    }

    private fun validateText(payload: Map<String, Any?>): ValidationResult {
        if (payload.keys != setOf("text")) return ValidationResult.Invalid("unexpected text fields")
        val text = payload["text"] as? String ?: return ValidationResult.Invalid("text missing")
        return if (text.length <= MAX_TEXT_CHARS) ValidationResult.Valid else ValidationResult.Invalid("text too large")
    }

    private val TIMING_KEYS = setOf("navigationMs", "ttfbMs", "longTaskMs")
    private val RESOURCE_KEYS = setOf("resourceCount", "transferBytes")
}
