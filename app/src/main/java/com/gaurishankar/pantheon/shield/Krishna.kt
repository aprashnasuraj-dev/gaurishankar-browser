package com.gaurishankar.pantheon.shield

import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.LinkedHashMap
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

/** Generic symbol-frequency analysis on bounded response clones. Adjacent matches are metadata only, never near-miss proof. */
class Krishna(private val capacity: Int = 100) {
    private data class Snapshot(val symbols: LongArray, val adjacentSimilarities: Int)
    private val history = ArrayDeque<Snapshot>(capacity)
    private var baseline: Map<Long, Double>? = null
    private var observations = 0

    fun observe(body: String?): KrishnaFinding? {
        val bounded = body?.take(MAX_BODY)?.trim().orEmpty()
        if (bounded.isEmpty()) return null
        val extracted = extract(bounded) ?: return null
        if (extracted.symbols.isEmpty()) return null
        if (history.size == capacity) history.removeFirst()
        history.addLast(Snapshot(extracted.symbols.take(MAX_SYMBOLS).toLongArray(), extracted.adjacentSimilarities))
        observations++
        val recent = distribution(history.takeLast(minOf(20, history.size)))
        if (baseline == null && history.size >= 20) baseline = recent
        val drift = baseline?.let { totalVariation(it, recent) > 0.35 } == true && history.size >= 20
        val adjacencyObserved = extracted.adjacentSimilarities > 0
        return KrishnaFinding(observations, extracted.symbols.size, adjacencyObserved, drift,
            quality = when { drift -> 0.08f; observations < 10 -> 0.72f; else -> 0.94f })
    }

    fun reset() { history.clear(); baseline = null; observations = 0 }
    fun historySize(): Int = history.size

    private data class Extraction(val symbols: List<Long>, val adjacentSimilarities: Int)
    private fun extract(text: String): Extraction? = runCatching {
        val settings = LoadSettings.builder().setLabel("krishna-symbols").setAllowDuplicateKeys(false)
            .setAllowRecursiveKeys(false).setMaxAliasesForCollections(4).build()
        val root = Load(settings).loadFromString(text)
        val symbols = ArrayList<Long>(MAX_SYMBOLS)
        var near = 0
        val queue = ArrayDeque<Pair<Any?, Int>>()
        queue.add(root to 0)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < MAX_NODES && symbols.size < MAX_SYMBOLS) {
            val (value, depth) = queue.removeFirst()
            if (depth > MAX_DEPTH || value == null) continue
            when (value) {
                is Map<*, *> -> value.entries.take(MAX_CHILDREN).forEach { (key, child) ->
                    val k = key?.toString()?.lowercase().orEmpty()
                    if (k in SYMBOL_KEYS) collectValue(child, symbols)
                    if (child is Map<*, *> || child is List<*>) queue.add(child to depth + 1)
                }
                is List<*> -> {
                    val row = value.take(MAX_CHILDREN).mapNotNull { scalarToken(it) }
                    row.take(MAX_SYMBOLS - symbols.size).forEach(symbols::add)
                    if (row.size >= 3) for (i in 0..row.size - 3) {
                        val a = row[i]; val b = row[i + 1]; val c = row[i + 2]
                        if ((a == b && b != c) || (a == c && a != b) || (b == c && a != b)) near++
                    }
                    value.take(MAX_CHILDREN).forEach { child -> if (child is Map<*, *> || child is List<*>) queue.add(child to depth + 1) }
                }
            }
        }
        Extraction(symbols, near)
    }.getOrNull()

    private fun collectValue(value: Any?, output: MutableList<Long>) {
        when (value) {
            is List<*> -> value.take(MAX_CHILDREN).forEach { scalarToken(it)?.let(output::add) }
            else -> scalarToken(value)?.let(output::add)
        }
    }
    private fun scalarToken(value: Any?): Long? = when (value) {
        is String, is Number -> sha64(value.toString().take(64))
        else -> null
    }
    private fun sha64(value: String): Long {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        var result = 0L
        for (i in 0 until 8) result = (result shl 8) or (bytes[i].toLong() and 0xff)
        return result
    }
    private fun distribution(snapshots: List<Snapshot>): Map<Long, Double> {
        val counts = LinkedHashMap<Long, Int>()
        var total = 0
        snapshots.forEach { snapshot -> snapshot.symbols.forEach { token -> counts[token] = (counts[token] ?: 0) + 1; total++ } }
        if (total == 0) return emptyMap()
        return counts.mapValues { it.value.toDouble() / total }
    }
    private fun totalVariation(a: Map<Long, Double>, b: Map<Long, Double>): Double {
        val keys = a.keys + b.keys
        return keys.sumOf { kotlin.math.abs((a[it] ?: 0.0) - (b[it] ?: 0.0)) } / 2.0
    }
    private fun <T> ArrayDeque<T>.takeLast(n: Int): List<T> = toList().takeLast(n)

    private companion object {
        const val MAX_BODY = 4096
        const val MAX_SYMBOLS = 64
        const val MAX_NODES = 128
        const val MAX_DEPTH = 4
        const val MAX_CHILDREN = 32
        val SYMBOL_KEYS = setOf("symbols", "symbol", "reels", "reel", "matrix", "grid", "board", "stops", "result")
    }
}
