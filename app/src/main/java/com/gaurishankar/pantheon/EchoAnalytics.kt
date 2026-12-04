package com.gaurishankar.pantheon

import java.security.MessageDigest
import java.util.LinkedHashMap

class EchoSchemaTracker(private val capacity: Int = 16) {
    data class Result(val baseline: Boolean, val matched: Boolean, val hash: String)
    private val schemas = object : LinkedHashMap<String, String>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > capacity
    }

    fun observe(url: String, body: String?, suppliedSchema: String?): Result? {
        val canonical = suppliedSchema?.take(4096)?.ifBlank { null }
            ?: KrishnaSchemaHasher.hashBoundedClone(body)?.joinToString("") { "%02x".format(it) }
            ?: return null
        val hash = if (canonical.length == 64 && canonical.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
            canonical.lowercase()
        } else {
            MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
        val key = KrishnaController.normalizePath(url).ifBlank { "unknown" }
        val previous = schemas[key]
        if (previous == null) {
            schemas[key] = hash
            return Result(baseline = true, matched = true, hash = hash)
        }
        return Result(baseline = false, matched = previous == hash, hash = hash)
    }

    fun reset() = schemas.clear()
    fun size(): Int = schemas.size
}

class EchoOutcomeBuffer(private val capacity: Int = 100) {
    data class Result(val retained: Int, val lossesInSeven: Int, val currentLossStreak: Int, val burst: Boolean)
    private val wins = BooleanArray(capacity)
    private var count = 0
    private var next = 0
    private var lossStreak = 0
    private var burstLatched = false

    fun observe(win: Boolean): Result {
        wins[next] = win
        next = (next + 1) % capacity
        if (count < capacity) count++
        lossStreak = if (win) 0 else lossStreak + 1
        val last = minOf(count, 7)
        var losses = 0
        for (offset in 0 until last) {
            val index = (next - 1 - offset + capacity) % capacity
            if (!wins[index]) losses++
        }
        val active = last == 7 && losses >= 5
        val triggered = active && !burstLatched
        burstLatched = active
        return Result(count, losses, lossStreak, triggered)
    }

    fun reset() {
        wins.fill(false)
        count = 0
        next = 0
        lossStreak = 0
        burstLatched = false
    }
}
