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
        val type = runCatching { WebExtensionMessageType.valueOf(message.optString("type")) }.getOrNull()
            ?: return ParseResult.Rejected("unsupported type")
        val payloadJson = message.optJSONObject("payload") ?: return ParseResult.Rejected("payload missing")
        val payload = payloadJson.toPrimitiveMap() ?: return ParseResult.Rejected("payload contains unsupported value")
        val envelope = WebExtensionEnvelope(
            version = message.optInt("version", -1),
            type = type,
            tabId = message.optString("tabId"),
            navigationId = message.optString("navigationId"),
            payload = payload,
        )
        val validation = WebExtensionProtocol.validate(envelope, expectedTabId, expectedNavigationId)
        if (validation is ValidationResult.Invalid) return ParseResult.Rejected(validation.reason)
        val parsed = when (type) {
            WebExtensionMessageType.NAVIGATION_TIMING -> ParsedWebExtensionMessage.NavigationTiming(
                navigationMs = (payload["navigationMs"] as? Number)?.toLong() ?: 0L,
                ttfbMs = (payload["ttfbMs"] as? Number)?.toLong(),
                longTaskMs = (payload["longTaskMs"] as? Number)?.toLong() ?: 0L,
            )
            WebExtensionMessageType.RESOURCE_TIMING -> ParsedWebExtensionMessage.ResourceTiming(
                resourceCount = (payload["resourceCount"] as Number).toInt(),
                transferBytes = (payload["transferBytes"] as? Number)?.toLong(),
            )
            WebExtensionMessageType.SELECTION, WebExtensionMessageType.OCR_TEXT ->
                ParsedWebExtensionMessage.Text(type, payload["text"] as String)
        }
        return ParseResult.Accepted(ValidatedWebExtensionMessage(envelope.tabId, envelope.navigationId, parsed))
    }

    private fun JSONObject.toPrimitiveMap(): Map<String, Any?>? {
        if (length() > 64) return null
        val out = linkedMapOf<String, Any?>()
        val keys = keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key.length > 128) return null
            val value = opt(key)
            out[key] = when (value) {
                JSONObject.NULL -> null
                is String, is Number, is Boolean -> value
                else -> return null
            }
        }
        return out
    }
}
