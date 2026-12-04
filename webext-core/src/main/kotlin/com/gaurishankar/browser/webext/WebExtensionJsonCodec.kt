package com.gaurishankar.browser.webext

import org.json.JSONObject

sealed interface ParsedWebExtensionMessage {
    data class NavigationTiming(val navigationMs: Long, val ttfbMs: Long?, val longTaskMs: Long) : ParsedWebExtensionMessage
    data class ResourceTiming(val resourceCount: Int, val transferBytes: Long?) : ParsedWebExtensionMessage
    data class Text(val type: WebExtensionMessageType, val text: String) : ParsedWebExtensionMessage
}

data class ValidatedWebExtensionMessage(
    val tabId: String,
    val navigationId: String,
    val message: ParsedWebExtensionMessage,
)

sealed interface ParseResult {
    data class Accepted(val value: ValidatedWebExtensionMessage) : ParseResult
    data class Rejected(val reason: String) : ParseResult
}

/** Strict JSON boundary used before page-provided data enters native feature modules. */
object WebExtensionJsonCodec {
    fun parse(message: JSONObject, expectedTabId: String, expectedNavigationId: String): ParseResult {
        val envelopeKeys = message.keySetOrNull() ?: return ParseResult.Rejected("invalid envelope")
        if (envelopeKeys != ENVELOPE_KEYS) return ParseResult.Rejected("unexpected envelope fields")

        val version = (message.opt("version") as? Number)?.toExactLongOrNull()
            ?: return ParseResult.Rejected("version missing or not integral")
        if (version !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) return ParseResult.Rejected("version out of range")

        val typeName = message.opt("type") as? String ?: return ParseResult.Rejected("type missing")
        val type = runCatching { WebExtensionMessageType.valueOf(typeName) }.getOrNull()
            ?: return ParseResult.Rejected("unsupported type")
        val tabId = message.opt("tabId") as? String ?: return ParseResult.Rejected("tabId missing")
        val navigationId = message.opt("navigationId") as? String ?: return ParseResult.Rejected("navigationId missing")
        val payloadJson = message.opt("payload") as? JSONObject ?: return ParseResult.Rejected("payload missing")
        val payload = payloadJson.toPrimitiveMap() ?: return ParseResult.Rejected("payload contains unsupported value")

        val envelope = WebExtensionEnvelope(
            version = version.toInt(),
            type = type,
            tabId = tabId,
            navigationId = navigationId,
            payload = payload,
        )
        val validation = WebExtensionProtocol.validate(envelope, expectedTabId, expectedNavigationId)
        if (validation is ValidationResult.Invalid) return ParseResult.Rejected(validation.reason)

        val parsed = when (type) {
            WebExtensionMessageType.NAVIGATION_TIMING -> {
                val navigationMs = (payload["navigationMs"] as Number).toExactLongOrNull()
                    ?: return ParseResult.Rejected("navigationMs is not integral")
                val ttfbMs = (payload["ttfbMs"] as? Number)?.toExactLongOrNull()
                val longTaskMs = (payload["longTaskMs"] as? Number)?.toExactLongOrNull() ?: 0L
                ParsedWebExtensionMessage.NavigationTiming(navigationMs, ttfbMs, longTaskMs)
            }
            WebExtensionMessageType.RESOURCE_TIMING -> {
                val resourceCount = (payload["resourceCount"] as Number).toExactLongOrNull()
                    ?: return ParseResult.Rejected("resourceCount is not integral")
                val transferBytes = (payload["transferBytes"] as? Number)?.toExactLongOrNull()
                ParsedWebExtensionMessage.ResourceTiming(resourceCount.toInt(), transferBytes)
            }
            WebExtensionMessageType.SELECTION, WebExtensionMessageType.OCR_TEXT ->
                ParsedWebExtensionMessage.Text(type, payload["text"] as String)
        }
        return ParseResult.Accepted(ValidatedWebExtensionMessage(envelope.tabId, envelope.navigationId, parsed))
    }

    private fun JSONObject.keySetOrNull(): Set<String>? {
        if (length() > MAX_ENVELOPE_FIELDS) return null
        val result = linkedSetOf<String>()
        val iterator = keys()
        while (iterator.hasNext()) {
            val key = iterator.next()
            if (key.length > MAX_KEY_CHARS) return null
            result += key
        }
        return result
    }

    private fun JSONObject.toPrimitiveMap(): Map<String, Any?>? {
        if (length() > MAX_PAYLOAD_FIELDS) return null
        val out = linkedMapOf<String, Any?>()
        val keys = keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key.length > MAX_KEY_CHARS) return null
            val value = opt(key)
            out[key] = when (value) {
                JSONObject.NULL -> null
                is String -> value.takeIf { it.length <= WebExtensionProtocol.MAX_TEXT_CHARS } ?: return null
                is Number, is Boolean -> value
                else -> return null
            }
        }
        return out
    }

    private val ENVELOPE_KEYS = setOf("version", "type", "tabId", "navigationId", "payload")
    private const val MAX_ENVELOPE_FIELDS = 8
    private const val MAX_PAYLOAD_FIELDS = 16
    private const val MAX_KEY_CHARS = 128
}
