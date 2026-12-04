package com.gaurishankar.pantheon.proofshield.evasion

enum class SemanticImpact { NONE, COSMETIC, TRANSPORT, BEHAVIORAL, FINANCIAL, RANDOMNESS }

data class SemanticConfigSnapshot(val version: String, val values: Map<String, Any?>)

data class SemanticConfigDiff(
    val changed: Boolean,
    val highestImpact: SemanticImpact,
    val changedPaths: Set<String>,
    val ignoredPaths: Set<String>,
    val explanation: String
)

class SemanticConfigComparator {
    private val ignoredTokens = setOf("timestamp", "time", "nonce", "trace", "requestid", "request_id", "padding", "theme", "label", "locale", "animation", "tracking", "sessionid")
    private val financialTokens = setOf("rtp", "payout", "paytable", "bet", "wager", "stake", "multiplier", "maxwin", "max_win", "jackpot", "fee", "commission")
    private val randomnessTokens = setOf("reel", "weight", "probability", "rng", "random", "distribution", "symboltable", "symbol_table")
    private val behavioralTokens = setOf("bonus", "feature", "mode", "state", "freespin", "free_spin", "respin")

    fun compare(baseline: SemanticConfigSnapshot, current: SemanticConfigSnapshot): SemanticConfigDiff {
        val oldAll = flatten(baseline.values)
        val newAll = flatten(current.values)
        val allPaths = oldAll.keys + newAll.keys
        val ignored = allPaths.filter { isIgnored(it) && oldAll[it] != newAll[it] }.toSet()
        val changed = allPaths.filter { !isIgnored(it) && oldAll[it] != newAll[it] }.toSet()
        if (changed.isEmpty()) {
            return SemanticConfigDiff(ignored.isNotEmpty(), if (ignored.isEmpty()) SemanticImpact.NONE else SemanticImpact.COSMETIC, emptySet(), ignored,
                if (ignored.isEmpty()) "No semantic change" else "Only cosmetic/dynamic fields changed")
        }
        val impacts = changed.map(::classify)
        val highest = impacts.maxByOrNull(::rank) ?: SemanticImpact.TRANSPORT
        return SemanticConfigDiff(true, highest, changed, ignored, "${changed.size} semantic path(s) changed; highest impact=${highest.name}")
    }

    private fun flatten(root: Map<String, Any?>): Map<String, String> {
        val output = linkedMapOf<String, String>()
        fun walk(path: String, value: Any?, depth: Int) {
            if (depth > 8 || output.size >= 2048) return
            when (value) {
                null -> output[path] = "null"
                is Map<*, *> -> value.entries.sortedBy { it.key.toString() }.take(256).forEach { (key, item) -> walk(join(path, key.toString()), item, depth + 1) }
                is Iterable<*> -> value.take(256).forEachIndexed { index, item -> walk(join(path, "[$index]"), item, depth + 1) }
                is Array<*> -> value.take(256).forEachIndexed { index, item -> walk(join(path, "[$index]"), item, depth + 1) }
                is Number -> output[path] = normalizeNumber(value)
                is Boolean -> output[path] = value.toString()
                else -> output[path] = value.toString().trim().take(512)
            }
        }
        root.entries.sortedBy { it.key }.forEach { (key, value) -> walk(key.lowercase(), value, 0) }
        return output
    }

    private fun normalizeNumber(value: Number): String = java.math.BigDecimal(value.toString()).stripTrailingZeros().toPlainString()
    private fun join(path: String, key: String): String = if (path.isBlank()) key.lowercase() else "$path.${key.lowercase()}"
    private fun tokens(path: String): Set<String> = path.lowercase().split('.', '[', ']', '_', '-').filter(String::isNotBlank).toSet()
    private fun isIgnored(path: String): Boolean = tokens(path).any { it in ignoredTokens }
    private fun classify(path: String): SemanticImpact {
        val compact = path.lowercase().replace("_", "")
        val tokenSet = tokens(path) + compact
        return when {
            tokenSet.any { it in financialTokens } || financialTokens.any { it.replace("_", "") in compact } -> SemanticImpact.FINANCIAL
            tokenSet.any { it in randomnessTokens } || randomnessTokens.any { it.replace("_", "") in compact } -> SemanticImpact.RANDOMNESS
            tokenSet.any { it in behavioralTokens } -> SemanticImpact.BEHAVIORAL
            else -> SemanticImpact.TRANSPORT
        }
    }
    private fun rank(value: SemanticImpact): Int = when(value) {
        SemanticImpact.NONE -> 0; SemanticImpact.COSMETIC -> 1; SemanticImpact.TRANSPORT -> 2
        SemanticImpact.BEHAVIORAL -> 3; SemanticImpact.RANDOMNESS -> 4; SemanticImpact.FINANCIAL -> 5
    }
}
