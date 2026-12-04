package com.gaurishankar.pantheon.proofshield

import com.gaurishankar.pantheon.ShieldEvent
import java.security.MessageDigest

/**
 * Last privacy boundary before browser observations enter durable Shield infrastructure.
 *
 * WebSocket text is reduced to a redacted 256-byte UTF-8 prefix. Binary payload bytes are never
 * retained. Hashes supplied by page probes are discarded when a credential indicator is present.
 */
object ShieldEventSanitizer {
    const val MAX_WEBSOCKET_TEXT_BYTES = 256

    private val sensitiveQuotedAssignment = Regex(
        pattern = """(?i)([\"']?(?:password|passwd|pwd|token|access[_-]?token|refresh[_-]?token|authorization|cookie|session(?:id|key|token)?|secret|api[_-]?key|sso[_-]?key)[\"']?\s*[:=]\s*)([\"'])(.{1,2048}?)(\2)"""
    )
    private val sensitiveBareAssignment = Regex(
        pattern = """(?i)([\"']?(?:password|passwd|pwd|token|access[_-]?token|refresh[_-]?token|authorization|cookie|session(?:id|key|token)?|secret|api[_-]?key|sso[_-]?key)[\"']?\s*[:=]\s*)([^\"'\s,;}&]{1,2048})"""
    )
    private val bearer = Regex("""(?i)\bbearer\s+[A-Za-z0-9._~+/=-]{4,2048}""")

    fun sanitize(event: ShieldEvent): ShieldEvent {
        if (event.type != "websocket_frame") return event

        val textFrame = event.payloadKind.equals("WEBSOCKET_TEXT", ignoreCase = true)
        val originalText = if (textFrame) event.body.orEmpty() else ""
        val detectedSensitive = event.sensitiveRedacted || sensitiveQuotedAssignment.containsMatchIn(originalText) ||
            sensitiveBareAssignment.containsMatchIn(originalText) || bearer.containsMatchIn(originalText)
        val redacted = if (textFrame) redact(originalText) else ""
        val boundedText = if (textFrame) boundedUtf8(redacted, MAX_WEBSOCKET_TEXT_BYTES).ifBlank { null } else null
        val boundedBytes = boundedText?.toByteArray(Charsets.UTF_8)?.size ?: 0
        val originalLength = maxOf(event.websocketPayloadLength, originalText.toByteArray(Charsets.UTF_8).size)
        val prefixTruncated = textFrame && originalLength > boundedBytes

        val upstreamHash = event.websocketPayloadHash.lowercase().takeIf { it.matches(Regex("[0-9a-f]{64}")) }.orEmpty()
        // Page-world messages are observable, not trusted. For text frames the native boundary only
        // retains a hash when the entire UTF-8 frame fits in the retained prefix and was inspected
        // locally. This prevents a forged probe message from correlating a credential hidden after
        // the 256-byte prefix. Binary frames have no retained body and may keep a bounded probe hash.
        val upstreamHashAllowed = !textFrame && !detectedSensitive
        val locallyHashableCompleteText = textFrame && !detectedSensitive && !prefixTruncated && !event.captureLimited && boundedText != null
        val payloadHash = when {
            detectedSensitive -> ""
            upstreamHashAllowed && upstreamHash.isNotBlank() -> upstreamHash
            locallyHashableCompleteText -> sha256(boundedText!!.toByteArray(Charsets.UTF_8))
            else -> ""
        }
        val hashComplete = !detectedSensitive && payloadHash.isNotBlank() && when {
            upstreamHashAllowed && upstreamHash.isNotBlank() -> event.websocketHashComplete
            else -> locallyHashableCompleteText
        }
        val hashedBytes = when {
            payloadHash.isBlank() -> 0
            event.websocketHashedBytes > 0 -> event.websocketHashedBytes.coerceAtMost(originalLength)
            hashComplete -> originalLength
            else -> minOf(originalLength, MAX_WEBSOCKET_TEXT_BYTES)
        }

        return event.copy(
            body = boundedText,
            captureLimited = event.captureLimited || prefixTruncated || (!hashComplete && originalLength > 0),
            websocketPayloadLength = originalLength.coerceAtLeast(0),
            websocketPayloadHash = payloadHash,
            websocketHashedBytes = hashedBytes,
            websocketHashComplete = hashComplete,
            sensitiveRedacted = detectedSensitive,
            reason = buildString {
                append(event.reason.take(180))
                if (detectedSensitive) {
                    if (isNotBlank()) append("; ")
                    append("sensitive websocket fields redacted; payload hash withheld")
                }
            }.take(240)
        )
    }

    private fun redact(value: String): String {
        val quotedRedacted = sensitiveQuotedAssignment.replace(value.take(4096)) { match ->
            val prefix = match.groupValues[1]
            val quote = match.groupValues[2]
            "$prefix$quote<redacted>$quote"
        }
        val assignmentsRedacted = sensitiveBareAssignment.replace(quotedRedacted) { match ->
            "${match.groupValues[1]}<redacted>"
        }
        return bearer.replace(assignmentsRedacted, "Bearer <redacted>")
    }

    private fun boundedUtf8(value: String, maxBytes: Int): String {
        if (value.isEmpty() || maxBytes <= 0) return ""
        val out = StringBuilder(minOf(value.length, maxBytes))
        var index = 0
        var bytes = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            val chars = String(Character.toChars(codePoint))
            val size = chars.toByteArray(Charsets.UTF_8).size
            if (bytes + size > maxBytes) break
            out.append(chars)
            bytes += size
            index += Character.charCount(codePoint)
        }
        return out.toString()
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
