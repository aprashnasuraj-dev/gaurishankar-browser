package com.gaurishankar.pantheon.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HudNoticeQueueTest {
    private data class Notice(val id: Int, val priority: Int)
    private fun queue(capacity: Int = 3) = HudNoticeQueue<Notice>(capacity) { it.priority }

    @Test fun lowerPriorityCannotEvictCritical() {
        val q = queue(2)
        q.offer(Notice(1, 2)); q.offer(Notice(2, 2)); q.offer(Notice(3, 0))
        assertEquals(2, q.size); assertEquals(1L, q.overflowCount)
        assertEquals(Notice(1, 2), q.poll()); assertEquals(Notice(2, 2), q.poll())
        assertNull(q.poll())
    }

    @Test fun overflowEvictsOldestLowestPriority() {
        val q = queue()
        q.offer(Notice(1, 0)); q.offer(Notice(2, 2)); q.offer(Notice(3, 0)); q.offer(Notice(4, 1))
        assertEquals(listOf(Notice(2, 2), Notice(3, 0), Notice(4, 1)), List(3) { q.poll() })
        assertEquals(1L, q.overflowCount)
    }

    @Test fun clearPreservesOverflowAccounting() {
        val q = queue(1)
        q.offer(Notice(1, 0)); q.offer(Notice(2, 0)); q.clear()
        assertEquals(0, q.size); assertNull(q.poll()); assertEquals(1L, q.overflowCount)
        q.offer(Notice(3, 1)); assertEquals(Notice(3, 1), q.poll())
    }

    @Test fun randomizedQueueMatchesReference() {
        val rng = java.util.Random(62026L)
        val q = queue(10)
        val ref = mutableListOf<Notice>()
        var dropped = 0L
        repeat(100_000) { i ->
            when (rng.nextInt(5)) {
                0 -> { assertEquals(ref.firstOrNull(), q.poll()); if (ref.isNotEmpty()) ref.removeAt(0) }
                1 -> { ref.clear(); q.clear() }
                else -> {
                    val n = Notice(i, rng.nextInt(3))
                    if (ref.size == 10) {
                        dropped++
                        val min = ref.minOf { it.priority }
                        if (n.priority >= min) { ref.removeAt(ref.indexOfFirst { it.priority == min }); ref.add(n) }
                    } else ref.add(n)
                    q.offer(n)
                }
            }
            assertEquals(ref.size, q.size); assertEquals(dropped, q.overflowCount)
        }
        assertEquals(ref, List(ref.size) { q.poll() })
    }
}
