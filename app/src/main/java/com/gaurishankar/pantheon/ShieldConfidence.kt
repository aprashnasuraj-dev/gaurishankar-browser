package com.gaurishankar.pantheon

/**
 * Evidence confidence, not a fairness verdict. A low score resets only Shield learning state.
 * Network traffic, Gecko sessions, timers, and touch handling are never gated by this singleton.
 */
object ShieldConfidence {
    private val values = ConfidenceComponent.entries.associateWith { INITIAL_SCORE }.toMutableMap()
    private var armed = true
    private var rearmAtMs = 0L

    @Synchronized
    fun consume(
        component: ConfidenceComponent,
        quality: Float,
        nowMs: Long = System.currentTimeMillis()
    ): ConfidenceUpdate {
        val bounded = quality.coerceIn(0f, 1f)
        val previous = values.getValue(component)
        values[component] = (previous * HISTORY_WEIGHT + bounded * SAMPLE_WEIGHT).coerceIn(0f, 1f)
        val score = currentScoreLocked()
        val trip = armed && score < TRIP_SCORE
        if (trip) {
            armed = false
            rearmAtMs = nowMs + REARM_DELAY_MS
        }
        return ConfidenceUpdate(score, trip)
    }

    @Synchronized
    fun getScore(): Float = currentScoreLocked()

    @Synchronized
    fun currentScore(): Float = currentScoreLocked()

    @Synchronized
    fun resetForJourney() {
        ConfidenceComponent.entries.forEach { values[it] = INITIAL_SCORE }
        armed = true
        rearmAtMs = 0L
    }

    /** Rebase after clearing poisoned learning buffers while keeping the breaker latch visible. */
    @Synchronized
    fun acknowledgeGlobalReset() {
        ConfidenceComponent.entries.forEach { component ->
            values[component] = maxOf(values.getValue(component), INITIAL_SCORE)
        }
    }

    @Synchronized
    fun canRearm(nowMs: Long = System.currentTimeMillis()): Boolean =
        !armed && nowMs >= rearmAtMs && currentScoreLocked() >= REARM_SCORE

    @Synchronized
    fun rearm() {
        armed = true
        rearmAtMs = 0L
    }

    @Synchronized
    fun componentScore(component: ConfidenceComponent): Float = values.getValue(component)

    private fun currentScoreLocked(): Float {
        val average = values.values.average().toFloat()
        val weakest = values.values.minOrNull() ?: INITIAL_SCORE
        return (WEAKEST_WEIGHT * weakest + AVERAGE_WEIGHT * average).coerceIn(0f, 1f)
    }

    private const val INITIAL_SCORE = 0.50f
    private const val HISTORY_WEIGHT = 0.65f
    private const val SAMPLE_WEIGHT = 0.35f
    private const val WEAKEST_WEIGHT = 0.55f
    private const val AVERAGE_WEIGHT = 0.45f
    private const val TRIP_SCORE = 0.30f
    private const val REARM_SCORE = 0.45f
    private const val REARM_DELAY_MS = 30_000L
}
