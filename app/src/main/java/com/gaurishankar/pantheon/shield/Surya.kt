package com.gaurishankar.pantheon.shield

import com.gaurishankar.pantheon.ShieldDispatchers
import java.net.URI
import java.security.MessageDigest
import java.util.LinkedHashMap
import kotlinx.coroutines.withContext
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

/** Bounded semantic/schema learning on the serialized I/O worker. */
class Surya(private val capacity: Int = 16) {
    private data class Key(val providerTag: String, val path: String)
    private data class Baseline(val hash: String, var observations: Int = 1)
    private val baselines = object : LinkedHashMap<Key, Baseline>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Baseline>?): Boolean = size > capacity
    }

    suspend fun observe(providerTag: String, url: String, body: String?, captureLimited: Boolean): SuryaFinding? =
        withContext(ShieldDispatchers.io) {
            val bounded = body?.take(MAX_BODY)?.trim().orEmpty()
            if (bounded.isEmpty()) return@withContext null
            val path = normalizePath(url)
            val canonical = canonicalSchema(bounded) ?: return@withContext null
            val hash = sha256(canonical)
            val key = Key(providerTag.take(64), path)
            val existing = baselines[key]
            if (existing == null) {
                baselines[key] = Baseline(hash)
                return@withContext SuryaFinding(hash, baseline = true, matched = true, captureLimited, path, if (captureLimited) 0.72f else 0.90f)
            }
            existing.observations++
            val matched = existing.hash == hash
            SuryaFinding(hash, baseline = false, matched = matched, captureLimited, path,
                quality = when { !matched -> 0.08f; captureLimited -> 0.72f; else -> 0.98f })
        }

    fun reset() = baselines.clear()
    fun size(): Int = baselines.size

    private fun canonicalSchema(text: String): String? = runCatching {
        val settings = LoadSettings.builder()
            .setLabel("surya-schema")
            .setAllowDuplicateKeys(false)
            .setAllowRecursiveKeys(false)
            .setMaxAliasesForCollections(4)
            .build()
        canonical(Load(settings).loadFromString(text), 0)
    }.getOrNull()

    private fun canonical(value: Any?, depth: Int): String {
        if (depth >= MAX_DEPTH) return type(value)
        return when (value) {
            is Map<*, *> -> value.entries.asSequence()
                .map { (it.key?.toString() ?: "null").take(96) to canonical(it.value, depth + 1) }
                .sortedBy { it.first }.take(MAX_KEYS).joinToString(prefix = "{", postfix = "}") { "${escape(it.first)}:${it.second}" }
            is List<*> -> value.asSequence().take(MAX_ARRAY).map { canonical(it, depth + 1) }.distinct().sorted()
                .joinToString(prefix = "[", postfix = "]")
            else -> type(value)
        }
    }

    private fun type(value: Any?): String = when (value) {
        null -> "null"; is Map<*, *> -> "object"; is List<*> -> "array"; is Boolean -> "boolean"
        is Byte, is Short, is Int, is Long, is java.math.BigInteger -> "integer"
        is Number -> "decimal"; is String, is Char -> "string"; else -> value.javaClass.simpleName.take(32)
    }
    private fun escape(value: String) = value.replace("\\", "\\\\").replace(":", "\\:")
    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }
    private fun normalizePath(url: String): String = runCatching { URI(url.take(4096)).path.orEmpty() }.getOrDefault("")
        .replace(Regex("/[0-9a-fA-F-]{8,}"), "/:id").replace(Regex("/\\d+"), "/:n").take(256)

    private companion object {
        const val MAX_BODY = 4096
        const val MAX_DEPTH = 4
        const val MAX_KEYS = 96
        const val MAX_ARRAY = 24
    }
}
