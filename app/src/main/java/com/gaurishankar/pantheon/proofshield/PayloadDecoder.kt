package com.gaurishankar.pantheon.proofshield

import com.gaurishankar.pantheon.ShieldEvent
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import org.json.JSONArray
import org.json.JSONObject

/** Bounded, non-invasive payload decoder. It never attempts TLS interception or arbitrary decryption. */
data class DecodedPayload(
    val sourceHash: String,
    val originalBytes: Int,
    val decodedBytes: Int,
    val level: DecoderLevel,
    val decoderPath: List<String>,
    val structured: Any?,
    val text: String?,
    val confidence: Double,
    val opaque: Boolean,
    val truncated: Boolean,
    val limitations: Set<String>
)

class PayloadDecoder(
    private val maxInputBytes: Int = 64 * 1024,
    private val maxDecodedBytes: Int = 128 * 1024,
    private val maxDepth: Int = 3
) {
    fun decode(event: ShieldEvent): DecodedPayload {
        val body = event.body
        if (body == null) {
            return DecodedPayload(
                sourceHash = event.websocketPayloadHash.ifBlank { sha256(ByteArray(0)) },
                originalBytes = event.websocketPayloadLength.coerceAtLeast(0),
                decodedBytes = 0,
                level = if (event.payloadKind.contains("BINARY", true)) DecoderLevel.D4_OPAQUE_ENVELOPE else DecoderLevel.D0_METADATA,
                decoderPath = listOf("metadata"),
                structured = null,
                text = null,
                confidence = 1.0,
                opaque = event.payloadKind.contains("BINARY", true),
                truncated = event.captureLimited || event.captureUnavailable,
                limitations = buildSet {
                    add("payload_not_available")
                    if (event.captureUnavailable) add("capture_unavailable")
                    if (event.captureLimited) add("capture_limited")
                }
            )
        }
        val raw = body.toByteArray(Charsets.UTF_8)
        val bounded = raw.copyOf(minOf(raw.size, maxInputBytes))
        val baseLimitations = linkedSetOf<String>()
        if (raw.size > bounded.size || event.captureLimited) baseLimitations += "input_truncated"
        if (event.captureUnavailable) baseLimitations += "capture_unavailable"
        return decodeBytes(bounded, raw.size, mutableListOf("utf8-source"), baseLimitations, 0)
    }

    private fun decodeBytes(
        bytes: ByteArray,
        originalBytes: Int,
        path: MutableList<String>,
        limitations: MutableSet<String>,
        depth: Int
    ): DecodedPayload {
        val hash = sha256(bytes)
        if (depth > maxDepth) {
            limitations += "transform_depth_limit"
            return opaque(hash, originalBytes, bytes.size, path, limitations)
        }

        if (isGzip(bytes)) {
            val inflated = runCatching { boundedInflate(GZIPInputStream(ByteArrayInputStream(bytes))) }.getOrNull()
            if (inflated != null) return decodeBytes(inflated, originalBytes, (path + "gzip").toMutableList(), limitations, depth + 1)
            limitations += "gzip_decode_failed"
        }
        if (looksZlib(bytes)) {
            val inflated = runCatching { boundedInflate(InflaterInputStream(ByteArrayInputStream(bytes))) }.getOrNull()
            if (inflated != null) return decodeBytes(inflated, originalBytes, (path + "deflate").toMutableList(), limitations, depth + 1)
            limitations += "deflate_decode_failed"
        }

        val text = decodeText(bytes)
        if (text != null) {
            parseJson(text)?.let { structured ->
                return DecodedPayload(hash, originalBytes, bytes.size, levelFor(path, DecoderLevel.D1_STRUCTURED_TEXT), path + "json",
                    structured, text.take(maxDecodedBytes), confidence = 0.98, opaque = false,
                    truncated = "input_truncated" in limitations, limitations = limitations)
            }
            parseForm(text)?.takeIf { it.isNotEmpty() }?.let { structured ->
                return DecodedPayload(hash, originalBytes, bytes.size, levelFor(path, DecoderLevel.D1_STRUCTURED_TEXT), path + "form",
                    structured, text.take(maxDecodedBytes), confidence = 0.92, opaque = false,
                    truncated = "input_truncated" in limitations, limitations = limitations)
            }
            decodeBase64(text)?.let { decoded ->
                return decodeBytes(decoded, originalBytes, (path + "base64").toMutableList(), limitations, depth + 1)
            }
            decodeHex(text)?.let { decoded ->
                return decodeBytes(decoded, originalBytes, (path + "hex").toMutableList(), limitations, depth + 1)
            }
            if (text.any { !it.isWhitespace() }) {
                return DecodedPayload(hash, originalBytes, bytes.size, levelFor(path, DecoderLevel.D1_STRUCTURED_TEXT), path + "text",
                    null, text.take(maxDecodedBytes), confidence = 0.65, opaque = false,
                    truncated = "input_truncated" in limitations, limitations = limitations + "unstructured_text")
            }
        }

        limitations += "unknown_binary_format"
        return opaque(hash, originalBytes, bytes.size, path + "opaque", limitations)
    }

    private fun levelFor(path: List<String>, fallback: DecoderLevel): DecoderLevel =
        if (path.any { it in setOf("gzip", "deflate", "base64", "hex") }) DecoderLevel.D2_COMMON_TRANSFORMS else fallback

    private fun opaque(
        hash: String,
        originalBytes: Int,
        decodedBytes: Int,
        path: List<String>,
        limitations: Set<String>
    ) = DecodedPayload(hash, originalBytes, decodedBytes, DecoderLevel.D4_OPAQUE_ENVELOPE, path,
        structured = null, text = null, confidence = 1.0, opaque = true,
        truncated = "input_truncated" in limitations, limitations = limitations)

    private fun boundedInflate(input: java.io.InputStream): ByteArray = input.use {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (output.size() < maxDecodedBytes) {
            val read = it.read(buffer, 0, minOf(buffer.size, maxDecodedBytes - output.size()))
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        output.toByteArray()
    }

    private fun decodeText(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return ""
        val utf8 = runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString() }.getOrNull()
        if (utf8 != null && printableRatio(utf8) >= 0.82) return utf8.trim()
        val latin = runCatching { String(bytes, Charset.forName("ISO-8859-1")) }.getOrNull()
        return latin?.takeIf { printableRatio(it) >= 0.90 }?.trim()
    }

    private fun printableRatio(value: String): Double {
        if (value.isEmpty()) return 1.0
        val printable = value.count { it == '\n' || it == '\r' || it == '\t' || !it.isISOControl() }
        return printable.toDouble() / value.length.toDouble()
    }

    private fun parseJson(text: String): Any? = runCatching {
        val trimmed = text.trim()
        when {
            trimmed.startsWith("{") -> jsonToKotlin(JSONObject(trimmed), 0)
            trimmed.startsWith("[") -> jsonToKotlin(JSONArray(trimmed), 0)
            else -> null
        }
    }.getOrNull()

    private fun jsonToKotlin(value: Any?, depth: Int): Any? {
        if (depth > 10) return "<depth-limit>"
        return when (value) {
            null, JSONObject.NULL -> null
            is JSONObject -> buildMap<String, Any?> {
                val keys = value.keys().asSequence().toList().sorted().take(512)
                keys.forEach { key -> put(key.take(160), jsonToKotlin(value.opt(key), depth + 1)) }
            }
            is JSONArray -> (0 until minOf(value.length(), 512)).map { jsonToKotlin(value.opt(it), depth + 1) }
            is Number, is Boolean -> value
            else -> value.toString().take(4096)
        }
    }

    private fun parseForm(text: String): Map<String, String> {
        if (!text.contains('=') || text.length > maxDecodedBytes) return emptyMap()
        return text.split('&').take(256).mapNotNull { part ->
            val key = part.substringBefore('=', "").trim()
            if (key.isBlank()) null else runCatching {
                URLDecoder.decode(key, "UTF-8").take(160) to URLDecoder.decode(part.substringAfter('=', ""), "UTF-8").take(4096)
            }.getOrNull()
        }.toMap()
    }

    private fun decodeBase64(text: String): ByteArray? {
        val compact = text.trim().removePrefix("base64,").replace("\n", "").replace("\r", "")
        if (compact.length !in 16..(maxInputBytes * 2) || compact.length % 4 != 0 || !compact.matches(Regex("[A-Za-z0-9+/=_-]+"))) return null
        return runCatching { Base64.getDecoder().decode(compact) }.getOrElse {
            runCatching { Base64.getUrlDecoder().decode(compact) }.getOrNull()
        }?.takeIf { it.isNotEmpty() && it.size <= maxDecodedBytes }
    }

    private fun decodeHex(text: String): ByteArray? {
        val compact = text.trim().removePrefix("0x")
        if (compact.length !in 16..(maxInputBytes * 2) || compact.length % 2 != 0 || !compact.matches(Regex("[0-9a-fA-F]+"))) return null
        return runCatching { ByteArray(compact.length / 2) { index -> compact.substring(index * 2, index * 2 + 2).toInt(16).toByte() } }.getOrNull()
    }

    private fun isGzip(bytes: ByteArray): Boolean = bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
    private fun looksZlib(bytes: ByteArray): Boolean = bytes.size >= 2 && bytes[0] == 0x78.toByte()
    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
