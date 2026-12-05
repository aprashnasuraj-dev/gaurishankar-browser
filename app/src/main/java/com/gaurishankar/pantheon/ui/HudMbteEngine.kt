package com.gaurishankar.pantheon.ui

/** Deterministic local Model-Based Transition Test Engine for HUD state hardening. */
internal object HudMbteEngine {
    data class Report(
        val passed: Boolean,
        val cases: Int,
        val failures: List<String>,
        val durationNanos: Long
    ) {
        fun summary(): String = if (passed) "MBTE PASS · $cases model transitions"
            else "MBTE FAIL · ${failures.size} failures / $cases transitions"
    }

    fun run(cycles: Int = 5_000): Report {
        val safeCycles = cycles.coerceIn(1, 50_000)
        val started = System.nanoTime()
        val failures = mutableListOf<String>()
        var cases = 0
        val bonus = LocalBonusObservation()
        repeat(safeCycles) { i ->
            val s = bonus.configure(true).session
            cases++
            if (bonus.observe(LocalBonusObservation.Event(s, 1, i + 1L, LocalBonusObservation.Kind.START)) != LocalBonusObservation.Result.STARTED) failures += "start@$i"
            cases++
            if (bonus.observe(LocalBonusObservation.Event(s, 1, i + 1L, LocalBonusObservation.Kind.START)) != LocalBonusObservation.Result.IGNORED_ORDER) failures += "duplicate@$i"
            cases++
            if (bonus.observe(LocalBonusObservation.Event(s, 2, i + 1L, LocalBonusObservation.Kind.END)) != LocalBonusObservation.Result.ENDED) failures += "end@$i"
            bonus.configure(false)
            cases++
            if (bonus.observe(LocalBonusObservation.Event(s, 3, i + 1L, LocalBonusObservation.Kind.START)) != LocalBonusObservation.Result.IGNORED_DISABLED) failures += "disabled@$i"
        }

        val queue = HudNoticeQueue<Int>(8) { it }
        repeat(64) { i -> queue.offer(i % 3); cases++ }
        while (queue.poll() != null) cases++
        if (queue.size != 0) failures += "queue-not-empty"
        return Report(failures.isEmpty(), cases, failures.take(16), System.nanoTime() - started)
    }
}
