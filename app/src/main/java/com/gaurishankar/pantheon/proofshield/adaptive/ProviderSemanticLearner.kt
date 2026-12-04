package com.gaurishankar.pantheon.proofshield.adaptive

import com.gaurishankar.pantheon.ShieldEvent
import java.net.URI
import kotlin.math.abs
import kotlin.math.max

internal enum class SchemaDriftSeverity { NONE, INFO, LEARNING, WARNING, CRITICAL }

internal data class SemanticSchemaDrift(
    val severity: SchemaDriftSeverity,
    val added: Set<String> = emptySet(),
    val removed: Set<String> = emptySet(),
    val typeChanges: Map<String, Pair<String, String>> = emptyMap(),
    val summary: String = ""
)

internal data class ProviderSemanticObservation(
    val hypotheses: Map<CanonicalField, FieldHypothesis>,
    val scopedSchemaTypes: Map<String, String>,
    val stableFieldObservations: Long,
    val stableSchema: Boolean,
    val drift: SemanticSchemaDrift
)

/**
 * Deterministic, provider-neutral semantic learner.
 *
 * It operates on already-decoded bounded structures. No raw payload, query value, header, cookie,
 * credential, or arbitrary object is retained. Field names are hypotheses until type and observed
 * behavior independently support them.
 */
internal class ProviderSemanticLearner(
    private val maxDepth: Int = 8,
    private val maxNodes: Int = 512,
    private val maxSchemaPaths: Int = 128
) {
    private data class Leaf(val path: String, val name: String, val value: Any?, val type: String)

    fun analyze(
        adapter: LearnedProviderAdapter,
        event: ShieldEvent,
        structured: Any?
    ): ProviderSemanticObservation? {
        if (structured !is Map<*, *> && structured !is Iterable<*>) return null
        val leaves = ArrayList<Leaf>(64)
        val schema = linkedMapOf<String, String>()
        flatten(structured, "$", 0, leaves, schema)
        if (schema.isEmpty()) return null

        val configurationContext = event.category in CONFIG_CATEGORIES || event.type in CONFIG_TYPES
        val candidates = linkedMapOf<CanonicalField, FieldHypothesis>()
        for (field in CanonicalField.entries) {
            if (configurationContext && field in FINANCIAL_FIELDS) continue
            val best = leaves.asSequence()
                .mapNotNull { leaf -> hypothesis(field, leaf, event) }
                .maxByOrNull { it.confidence }
            if (best != null && best.confidence >= MIN_CANDIDATE_CONFIDENCE) candidates[field] = best
        }

        val scope = endpointScope(event.url)
        val scoped = schema.entries.asSequence()
            .take(maxSchemaPaths.coerceAtLeast(1))
            .associate { (path, type) -> "$scope::$path" to type }
        val drift = compareSchema(adapter, scope, scoped)
        val stableFields = candidates.values.count { it.confidence >= STABLE_FIELD_CONFIDENCE }.toLong()
        return ProviderSemanticObservation(
            hypotheses = candidates,
            scopedSchemaTypes = scoped,
            stableFieldObservations = stableFields,
            stableSchema = drift.severity in setOf(SchemaDriftSeverity.NONE, SchemaDriftSeverity.INFO),
            drift = drift
        )
    }

    private fun hypothesis(field: CanonicalField, leaf: Leaf, event: ShieldEvent): FieldHypothesis? {
        val normalized = normalize(leaf.name)
        if (normalized.isBlank()) return null
        var lexical = lexicalScore(field, normalized)
        if (field in FINANCIAL_FIELDS && NEGATIVE_FINANCIAL_TOKENS.any(normalized::contains)) lexical *= 0.25
        if (lexical <= 0.0) return null
        val typeScore = typeScore(field, leaf.type)
        val behavioral = behavioralScore(field, leaf.value, event)
        val confidence = (lexical * 0.50 + typeScore * 0.20 + behavioral * 0.30).coerceIn(0.0, 1.0)
        return FieldHypothesis(
            path = leaf.path,
            canonicalField = field,
            lexicalScore = lexical,
            typeScore = typeScore,
            behavioralScore = behavioral,
            reconciliationScore = 0.0,
            observations = 1,
            contradictions = 0,
            confidence = confidence
        ).bounded()
    }

    private fun lexicalScore(field: CanonicalField, normalized: String): Double {
        val aliases = ALIASES.getValue(field)
        if (normalized in aliases) return 1.0
        if (aliases.any { alias -> normalized.length >= 4 && (normalized.contains(alias) || alias.contains(normalized)) }) return 0.72
        return 0.0
    }

    private fun typeScore(field: CanonicalField, type: String): Double = when (field) {
        CanonicalField.WAGER,
        CanonicalField.PAYOUT,
        CanonicalField.BALANCE_BEFORE,
        CanonicalField.BALANCE_AFTER -> if (type == "NUMBER") 1.0 else 0.0
        CanonicalField.ROUND_ID,
        CanonicalField.CURRENCY,
        CanonicalField.GAME_ID,
        CanonicalField.FEATURE_MODE,
        CanonicalField.SETTLEMENT_ID,
        CanonicalField.SETTLEMENT_STATUS -> if (type in setOf("STRING", "NUMBER")) 1.0 else 0.1
    }

    private fun behavioralScore(field: CanonicalField, value: Any?, event: ShieldEvent): Double = when (field) {
        CanonicalField.ROUND_ID -> similarity(value?.toString(), event.roundId)
        CanonicalField.WAGER -> numericSimilarity(value, event.bet)
        CanonicalField.PAYOUT -> numericSimilarity(value, event.win)
        else -> 0.0
    }

    private fun numericSimilarity(value: Any?, expected: Double?): Double {
        val actual = (value as? Number)?.toDouble() ?: value?.toString()?.toDoubleOrNull() ?: return 0.0
        val target = expected?.takeIf(Double::isFinite) ?: return 0.0
        val tolerance = max(1e-9, abs(target) * 1e-8)
        return if (abs(actual - target) <= tolerance) 1.0 else 0.0
    }

    private fun similarity(actual: String?, expected: String?): Double {
        if (actual.isNullOrBlank() || expected.isNullOrBlank()) return 0.0
        return if (actual.take(160) == expected.take(160)) 1.0 else 0.0
    }

    private fun compareSchema(
        adapter: LearnedProviderAdapter,
        scope: String,
        current: Map<String, String>
    ): SemanticSchemaDrift {
        val prefix = "$scope::"
        val previous = adapter.schemaTypes.filterKeys { it.startsWith(prefix) }
        if (previous.isEmpty()) return SemanticSchemaDrift(SchemaDriftSeverity.NONE, summary = "schema baseline learned")
        val added = current.keys - previous.keys
        val removed = previous.keys - current.keys
        val typeChanges = (previous.keys intersect current.keys).mapNotNull { path ->
            val before = previous[path].orEmpty()
            val after = current[path].orEmpty()
            if (before == after) null else path to (before to after)
        }.toMap()
        val financialPaths = adapter.fieldHypotheses
            .filterKeys { it in FINANCIAL_FIELDS }
            .values.map { it.path }.toSet()
        val criticalTypeChange = typeChanges.keys.any { scopedPath -> financialPaths.any(scopedPath::endsWith) }
        val removedFinancial = removed.any { scopedPath -> financialPaths.any(scopedPath::endsWith) }
        val severity = when {
            criticalTypeChange -> SchemaDriftSeverity.CRITICAL
            removedFinancial -> SchemaDriftSeverity.WARNING
            typeChanges.isNotEmpty() || removed.isNotEmpty() -> SchemaDriftSeverity.LEARNING
            added.isNotEmpty() -> SchemaDriftSeverity.INFO
            else -> SchemaDriftSeverity.NONE
        }
        val summary = when (severity) {
            SchemaDriftSeverity.CRITICAL -> "financial field type changed"
            SchemaDriftSeverity.WARNING -> "mapped financial field disappeared"
            SchemaDriftSeverity.LEARNING -> "schema changed; adapter relearning"
            SchemaDriftSeverity.INFO -> "additive schema change"
            SchemaDriftSeverity.NONE -> "schema stable"
        }
        return SemanticSchemaDrift(severity, added.takeBounded(), removed.takeBounded(), typeChanges.entries.take(32).associate { it.toPair() }, summary)
    }

    private fun flatten(
        value: Any?,
        path: String,
        depth: Int,
        leaves: MutableList<Leaf>,
        schema: MutableMap<String, String>
    ) {
        if (schema.size >= maxNodes.coerceAtLeast(1)) return
        val type = typeOf(value)
        schema[path.take(512)] = type
        if (depth >= maxDepth.coerceAtLeast(1)) return
        when (value) {
            is Map<*, *> -> value.entries.asSequence().take(256).forEach { (key, child) ->
                if (schema.size >= maxNodes) return@forEach
                val rawName = key?.toString()?.take(96).orEmpty()
                val childPath = "$path.${escapePath(rawName)}".take(512)
                if (child is Map<*, *> || child is Iterable<*>) flatten(child, childPath, depth + 1, leaves, schema)
                else {
                    schema[childPath] = typeOf(child)
                    leaves += Leaf(childPath, rawName, child, typeOf(child))
                }
            }
            is Iterable<*> -> value.asSequence().take(16).forEach { child ->
                if (schema.size >= maxNodes) return@forEach
                val childPath = "$path[]".take(512)
                if (child is Map<*, *> || child is Iterable<*>) flatten(child, childPath, depth + 1, leaves, schema)
                else schema[childPath] = typeOf(child)
            }
        }
    }

    private fun endpointScope(url: String): String {
        val path = runCatching { URI(url.take(4096)).path.orEmpty() }.getOrDefault("")
        val normalized = path.split('/').filter(String::isNotBlank).take(16).joinToString("/") { segment ->
            val value = segment.lowercase().take(64)
            when {
                value.matches(Regex("[0-9]{3,}")) -> ":number"
                value.matches(Regex("[0-9a-f]{16,}")) -> ":hex-id"
                else -> value
            }
        }
        return "/$normalized".take(256)
    }

    private fun typeOf(value: Any?): String = when (value) {
        null -> "NULL"
        is Boolean -> "BOOLEAN"
        is Number -> "NUMBER"
        is String -> "STRING"
        is Map<*, *> -> "OBJECT"
        is Iterable<*> -> "ARRAY"
        else -> "OTHER"
    }

    private fun normalize(value: String): String = value.lowercase().replace(Regex("[^a-z0-9]"), "")
    private fun escapePath(value: String): String = value.replace(Regex("[^A-Za-z0-9_\\-]"), "_").take(96)
    private fun <T> Set<T>.takeBounded(): Set<T> = this.asSequence().take(32).toSet()

    private companion object {
        const val MIN_CANDIDATE_CONFIDENCE = 0.55
        const val STABLE_FIELD_CONFIDENCE = 0.75
        val CONFIG_CATEGORIES = setOf("CONFIG", "PAYTABLE", "MANIFEST")
        val CONFIG_TYPES = setOf("config_snapshot", "paytable", "manifest", "game_config")
        val FINANCIAL_FIELDS = setOf(
            CanonicalField.WAGER,
            CanonicalField.PAYOUT,
            CanonicalField.BALANCE_BEFORE,
            CanonicalField.BALANCE_AFTER
        )
        val NEGATIVE_FINANCIAL_TOKENS = setOf("max", "maximum", "limit", "cap", "pool", "potential", "totalpossible")
        val ALIASES = mapOf(
            CanonicalField.ROUND_ID to setOf("roundid", "round", "playid", "ticketid", "cycleid", "gamecycleid"),
            CanonicalField.WAGER to setOf("bet", "betamount", "wager", "wageramount", "stake", "stakeamount", "totalbet"),
            CanonicalField.PAYOUT to setOf("win", "winamount", "payout", "payoutamount", "prize", "prizeamount", "award", "paidamount"),
            CanonicalField.BALANCE_BEFORE to setOf("balancebefore", "previousbalance", "oldbalance", "openingbalance"),
            CanonicalField.BALANCE_AFTER to setOf("balanceafter", "newbalance", "closingbalance", "walletbalance", "balance"),
            CanonicalField.CURRENCY to setOf("currency", "currencycode", "coin", "denomination"),
            CanonicalField.GAME_ID to setOf("gameid", "gamecode", "slug", "gamekey"),
            CanonicalField.FEATURE_MODE to setOf("featuremode", "gamemode", "mode", "bonusmode", "freespinmode"),
            CanonicalField.SETTLEMENT_ID to setOf("settlementid", "transactionid", "txid", "ledgerid"),
            CanonicalField.SETTLEMENT_STATUS to setOf("settlementstatus", "transactionstatus", "status", "settled")
        )
    }
}
