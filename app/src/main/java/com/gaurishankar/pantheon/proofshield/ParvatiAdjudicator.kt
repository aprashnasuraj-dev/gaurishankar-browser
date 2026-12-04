package com.gaurishankar.pantheon.proofshield

import java.util.LinkedHashMap

data class UserAction(
    val id: String,
    val title: String,
    val explanation: String,
    val nextAction: String,
    val grade: ProofGrade,
    val shield: ShieldId,
    val fingerprint: String
)

/** Single final-warning path with bounded fingerprint suppression. */
class ParvatiAdjudicator(private val dedupeCapacity: Int = 128) {
    private val emitted = object : LinkedHashMap<String, Long>(dedupeCapacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > dedupeCapacity
    }

    @Synchronized fun adjudicate(action: UserAction, nowMs: Long, cooldownMs: Long = 30_000L): UserAction? {
        val previous = emitted[action.fingerprint]
        if (previous != null && nowMs - previous < cooldownMs) return null
        emitted[action.fingerprint] = nowMs
        return action
    }

    @Synchronized fun reset() = emitted.clear()
    @Synchronized fun remembered(): Int = emitted.size
}
