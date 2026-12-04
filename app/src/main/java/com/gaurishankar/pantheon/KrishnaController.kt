package com.gaurishankar.pantheon

import java.net.URI
import java.security.MessageDigest
import java.util.LinkedHashMap
import java.util.zip.CRC32
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

enum class ResourceRole { BOOTSTRAP, GAME_CONFIG, PAYTABLE, PROVIDER_MANIFEST, DYNAMIC_ROUND, UNKNOWN }
data class KrishnaKey(val journeyId: String, val normalizedPath: String)
data class KrishnaDigest(val crc32: Long, val sha256: ByteArray, val schemaSha256: ByteArray?)
data class PreparedConfigObservation(val event: ShieldEvent, val schemaSha256: ByteArray?)

sealed interface KrishnaFinding {
    data object Ignored : KrishnaFinding
    data object BaselineStored : KrishnaFinding
    data object Stable : KrishnaFinding
    data object Deferred : KrishnaFinding
    data class PayloadChanged(val path: String) : KrishnaFinding
    data class SchemaDriftDetected(val before: ByteArray?, val after: ByteArray?, val path: String) : KrishnaFinding
}

/** Builds a bounded temporary shallow schema copy. The captured response string is never changed. */
object KrishnaSchemaHasher {
    fun hashBoundedClone(jsonText: String?): ByteArray? {
        val bounded = jsonText?.take(MAX_JSON_CHARS)?.trim().orEmpty()
        if (bounded.isEmpty()) return null
        return runCatching {
            val settings = LoadSettings.builder()
                .setLabel("krishna-bounded-schema")
                .setAllowDuplicateKeys(false)
                .setAllowRecursiveKeys(false)
                .setMaxAliasesForCollections(8)
                .build()
            val parsed = Load(settings).loadFromString(bounded)
            val canonical = when (parsed) {
                is Map<*, *> -> canonicalMap(parsed)
                is List<*> -> canonicalList(parsed)
                else -> "root:${valueClass(parsed)}"
            }
            MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        }.getOrNull()
    }

    private fun canonicalMap(source: Map<*, *>): String {
        val entries = source.entries
            .map { (it.key?.toString() ?: "null").take(128) to valueClass(it.value) }
            .sortedBy { it.first }
            .take(MAX_SCHEMA_KEYS)
        val shallowClone = LinkedHashMap<String, String>(entries.size)
        for ((key, type) in entries) shallowClone[key] = type
        return shallowClone.entries.joinToString(prefix = "object{", postfix = "}", separator = ",") {
            escape(it.key) + ":" + it.value
        }
    }

    private fun canonicalList(source: List<*>): String {
        val classes = LinkedHashSet<String>()
        val limit = minOf(source.size, MAX_ARRAY_SAMPLES)
        for (index in 0 until limit) classes += valueClass(source[index])
        return classes.sorted().joinToString(prefix = "array[", postfix = "]", separator = ",")
    }

    private fun valueClass(value: Any?): String = when (value) {
        null -> "null"
        is Map<*, *> -> "object"
        is List<*> -> "array"
        is Boolean -> "boolean"
        is Byte, is Short, is Int, is Long, is java.math.BigInteger -> "integer"
        is Float, is Double, is java.math.BigDecimal -> "decimal"
        is Number -> "number"
        is String, is Char -> "string"
        else -> value.javaClass.simpleName.lowercase().take(32)
    }

    private fun escape(value: String): String = value.replace("\\", "\\\\").replace(":", "\\:").take(128)

    private const val MAX_JSON_CHARS = 4096
    private const val MAX_SCHEMA_KEYS = 128
    private const val MAX_ARRAY_SAMPLES = 32
}

class KrishnaController(
    private val stateStore: ShieldStateStore,
    errorSink: (ModuleId, Throwable) -> Unit
) : ShieldModule(ModuleId.KRISHNA, errorSink) {
    private data class Baseline(val digest: KrishnaDigest, var subsequentFetches: Int = 0)

    private val baselines = object : LinkedHashMap<KrishnaKey, Baseline>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<KrishnaKey, Baseline>?): Boolean = size > 16
    }
    private var driftLatched = false

    fun onResponse(journeyId: String, prepared: PreparedConfigObservation): KrishnaFinding? = protect {
        val event = prepared.event
        val role = classifyResource(event.url)
        if (role !in CONFIG_ROLES) return@protect KrishnaFinding.Ignored
        val payload = event.body?.toByteArray(Charsets.UTF_8) ?: return@protect KrishnaFinding.Ignored
        val path = normalizePath(event.url)
        val key = KrishnaKey(journeyId, path)
        val digest = KrishnaDigest(fastCrc32(payload), verifySha256(payload), prepared.schemaSha256)
        val existing = baselines[key]
        if (existing == null) {
            baselines[key] = Baseline(digest)
            if (!driftLatched) stateStore.setModule(ModuleId.KRISHNA, ModuleHealth.ACTIVE)
            return@protect KrishnaFinding.BaselineStored
        }
        existing.subsequentFetches++
        if (existing.subsequentFetches !in COMPARE_FETCHES) return@protect KrishnaFinding.Deferred

        val contentSame = existing.digest.crc32 == digest.crc32 &&
            existing.digest.sha256.contentEquals(digest.sha256)
        val schemaSame = when {
            existing.digest.schemaSha256 == null && digest.schemaSha256 == null -> true
            existing.digest.schemaSha256 == null || digest.schemaSha256 == null -> false
            else -> existing.digest.schemaSha256.contentEquals(digest.schemaSha256)
        }

        when {
            contentSame && schemaSame -> {
                if (!driftLatched) stateStore.setModule(ModuleId.KRISHNA, ModuleHealth.ACTIVE)
                KrishnaFinding.Stable
            }
            !schemaSame -> {
                driftLatched = true
                stateStore.configDrift(
                    "Configuration schema drift: $path ${shortDigest(existing.digest.schemaSha256)} → ${shortDigest(digest.schemaSha256)}",
                    semantic = true
                )
                KrishnaFinding.SchemaDriftDetected(existing.digest.schemaSha256, digest.schemaSha256, path)
            }
            else -> {
                stateStore.configDrift("Configuration payload changed while schema remained stable: $path", semantic = false)
                KrishnaFinding.PayloadChanged(path)
            }
        }
    }

    fun resetForJourney() {
        baselines.clear()
        driftLatched = false
        resetBreaker()
    }

    fun baselineCount(): Int = baselines.size

    override fun onBypassed() {
        stateStore.setModule(ModuleId.KRISHNA, ModuleHealth.WARNING)
    }

    companion object {
        private val CONFIG_ROLES = setOf(
            ResourceRole.BOOTSTRAP,
            ResourceRole.GAME_CONFIG,
            ResourceRole.PAYTABLE,
            ResourceRole.PROVIDER_MANIFEST
        )
        private val COMPARE_FETCHES = setOf(5, 10, 15)

        fun classifyResource(url: String): ResourceRole {
            val parsed = runCatching { URI(url) }.getOrNull()
            val path = (parsed?.path ?: url.substringBefore('?').substringBefore('#')).lowercase()
            val query = parsed?.rawQuery.orEmpty().lowercase()
            val dynamicText = "$path?$query"
            val dynamic = listOf("fg5/req", "spin", "bet", "round", "win").any(dynamicText::contains)
            return when {
                dynamic -> ResourceRole.DYNAMIC_ROUND
                path.contains("paytable") -> ResourceRole.PAYTABLE
                path.contains("bootstrap") -> ResourceRole.BOOTSTRAP
                path.contains("manifest") -> ResourceRole.PROVIDER_MANIFEST
                path.contains("config") -> ResourceRole.GAME_CONFIG
                else -> ResourceRole.UNKNOWN
            }
        }

        fun normalizePath(url: String): String = runCatching {
            val uri = URI(url)
            val host = uri.host?.lowercase().orEmpty()
            val path = uri.path?.replace(Regex("/+"), "/")?.lowercase().orEmpty()
            "$host$path".take(512)
        }.getOrElse {
            url.substringBefore('?').substringBefore('#').lowercase().take(512)
        }

        fun fastCrc32(payload: ByteArray, maxBytes: Int = 512): Long = CRC32().run {
            update(payload, 0, minOf(payload.size, maxBytes))
            value
        }

        fun verifySha256(payload: ByteArray, maxBytes: Int = 4096): ByteArray =
            MessageDigest.getInstance("SHA-256").run {
                update(payload, 0, minOf(payload.size, maxBytes))
                digest()
            }

        private fun shortDigest(bytes: ByteArray?): String =
            bytes?.take(6)?.joinToString("") { "%02x".format(it) } ?: "unavailable"
    }
}
