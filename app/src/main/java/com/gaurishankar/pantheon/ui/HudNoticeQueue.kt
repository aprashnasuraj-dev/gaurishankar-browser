package com.gaurishankar.pantheon.ui

/** Main-thread-owned bounded queue; a lower-priority arrival cannot evict a higher-priority notice. */
internal class HudNoticeQueue<T>(private val capacity: Int, private val priority: (T) -> Int) {
    init { require(capacity > 0) }
    private val pending = mutableListOf<T>()
    var overflowCount: Long = 0
        private set
    val size: Int get() = pending.size

    fun offer(value: T) {
        if (pending.size == capacity) {
            val victim = pending.indices.minByOrNull { priority(pending[it]) }!!
            overflowCount++
            if (priority(value) < priority(pending[victim])) return
            pending.removeAt(victim)
        }
        pending.add(value)
    }

    fun poll(): T? = if (pending.isEmpty()) null else pending.removeAt(0)
    fun clear() = pending.clear()
}
