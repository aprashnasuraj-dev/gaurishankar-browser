package com.gaurishankar.pantheon.ui

/** Explicit synthetic/local replay events only. No external source, wagering or game control. */
internal class LocalBonusObservation {
    enum class Kind { START, END, OTHER }
    enum class Result { STARTED, ENDED, IGNORED_DISABLED, IGNORED_STALE, IGNORED_ORDER, IGNORED_INVALID }
    data class Event(val session: Long, val sequence: Long, val bonusId: Long, val kind: Kind)
    data class Snapshot(val enabled: Boolean, val session: Long, val activeBonusId: Long?, val starts: Long)
    private var enabled = false
    private var session = 0L
    private var lastSequence = 0L
    private var active: Long? = null
    private var starts = 0L
    private var lastStartedId = 0L

    fun configure(enable: Boolean): Snapshot {
        if (enabled != enable) {
            enabled = enable
            newSession()
        }
        return snapshot()
    }

    fun newSession(): Snapshot {
        session++
        lastSequence = 0L
        active = null
        starts = 0L
        lastStartedId = 0L
        return snapshot()
    }

    fun snapshot() = Snapshot(enabled, session, active, starts)

    fun observe(event: Event): Result {
        if (!enabled) return Result.IGNORED_DISABLED
        if (event.session != session) return Result.IGNORED_STALE
        if (event.sequence <= lastSequence) return Result.IGNORED_ORDER
        if (event.bonusId <= 0L) return Result.IGNORED_INVALID
        return when (event.kind) {
            Kind.START -> {
                if (active != null || event.bonusId <= lastStartedId) Result.IGNORED_INVALID
                else { active = event.bonusId; lastStartedId = event.bonusId; starts++; lastSequence = event.sequence; Result.STARTED }
            }
            Kind.END -> {
                if (active != event.bonusId) Result.IGNORED_INVALID
                else { active = null; lastSequence = event.sequence; Result.ENDED }
            }
            Kind.OTHER -> Result.IGNORED_INVALID
        }
    }
}
