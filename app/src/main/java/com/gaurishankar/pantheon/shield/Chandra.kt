package com.gaurishankar.pantheon.shield

import java.util.LinkedHashMap
import kotlin.math.abs

/** Robust timing profile using one bounded 50-sample window per provider/category. */
class Chandra(private val windowSize: Int = 50, private val modelCapacity: Int = 12) {
    private class Window(private val capacity: Int) {
        private val values = LongArray(capacity)
        private var count = 0
        private var next = 0
        fun add(value: Long) { values[next] = value; next = (next + 1) % capacity; if (count < capacity) count++ }
        fun size() = count
        fun copySorted(): LongArray = LongArray(count) { values[(next - count + it + capacity) % capacity] }.also { it.sort() }
    }
    private val models = object : LinkedHashMap<String, Window>(modelCapacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Window>?): Boolean = size > modelCapacity
    }

    fun observe(providerTag: String, category: String, durationMs: Long): ChandraFinding {
        val bounded = durationMs.coerceIn(0L, 300_000L)
        val key = "${providerTag.take(48)}|${category.take(24)}"
        val window = models.getOrPut(key) { Window(windowSize) }
        val before = window.copySorted()
        val median = median(before)
        val mad = mad(before, median)
        val enough = before.size >= 10
        val threshold = median + 3.0 * maxOf(1.0, mad)
        val anomaly = enough && bounded.toDouble() > threshold
        window.add(bounded)
        return ChandraFinding(window.size(), bounded, median, mad, anomaly,
            quality = when { !enough -> 0.72f; anomaly -> 0.05f; else -> 0.98f })
    }

    fun reset() = models.clear()
    fun modelCount(): Int = models.size

    private fun median(values: LongArray): Double {
        if (values.isEmpty()) return 0.0
        val mid = values.size / 2
        return if (values.size % 2 == 0) (values[mid - 1] + values[mid]) / 2.0 else values[mid].toDouble()
    }
    private fun mad(values: LongArray, median: Double): Double {
        if (values.isEmpty()) return 0.0
        val deviations = values.map { abs(it - median) }.sorted()
        val mid = deviations.size / 2
        return if (deviations.size % 2 == 0) (deviations[mid - 1] + deviations[mid]) / 2.0 else deviations[mid]
    }
}
