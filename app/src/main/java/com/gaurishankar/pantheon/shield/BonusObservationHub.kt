package com.gaurishankar.pantheon.shield

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class BonusObservationTransition { TRIGGERED, CLEARED, UNCHANGED, IGNORED_DISABLED }

data class BonusObservationSnapshot(
    val enabled: Boolean = false,
    val active: Boolean = false,
    val triggerCount: Long = 0L,
    val lastObservedAtMs: Long = 0L,
    val lastSource: String = "",
    val lastDetail: String = "",
    val revision: Long = 0L
)

/**
 * Process-local observational bonus state. It never initiates game actions and accepts only
 * already-classified Shield observations.
 */
object BonusObservationHub {
    private val atomic = AtomicReference(BonusObservationSnapshot())
    private val mutable = MutableStateFlow(atomic.get())
    val state: StateFlow<BonusObservationSnapshot> = mutable.asStateFlow()

    fun snapshot(): BonusObservationSnapshot = atomic.get()

    @Synchronized
    fun configure(enabled: Boolean): BonusObservationSnapshot {
        val current = atomic.get()
        if (current.enabled == enabled) return current
        val next = current.copy(
            enabled = enabled,
            active = false,
            lastDetail = if (enabled) "Waiting for classified bonus evidence" else "Bonus observations disabled",
            revision = current.revision + 1
        )
        publish(next)
        return next
    }

    @Synchronized
    fun resetPage(): BonusObservationSnapshot {
        val current = atomic.get()
        val next = current.copy(
            active = false,
            lastDetail = if (current.enabled) "New page; waiting for classified bonus evidence" else current.lastDetail,
            revision = current.revision + 1
        )
        publish(next)
        return next
    }

    @Synchronized
    fun resetJourney(): BonusObservationSnapshot {
        val current = atomic.get()
        val next = BonusObservationSnapshot(
            enabled = current.enabled,
            lastDetail = if (current.enabled) "New journey; waiting for classified bonus evidence" else "Bonus observations disabled",
            revision = current.revision + 1
        )
        publish(next)
        return next
    }

    @Synchronized
    fun observeOutcome(
        bonus: Boolean,
        source: String,
        timestampMs: Long,
        detail: String
    ): BonusObservationTransition {
        val current = atomic.get()
        if (!current.enabled) return BonusObservationTransition.IGNORED_DISABLED
        val safeAt = timestampMs.coerceAtLeast(0L)
        val safeSource = source.take(48)
        val safeDetail = detail.take(160)
        val transition = when {
            bonus && !current.active -> BonusObservationTransition.TRIGGERED
            !bonus && current.active -> BonusObservationTransition.CLEARED
            else -> BonusObservationTransition.UNCHANGED
        }
        val next = when (transition) {
            BonusObservationTransition.TRIGGERED -> current.copy(
                active = true,
                triggerCount = (current.triggerCount + 1L).coerceAtMost(Long.MAX_VALUE),
                lastObservedAtMs = maxOf(current.lastObservedAtMs, safeAt),
                lastSource = safeSource,
                lastDetail = safeDetail.ifBlank { "Bonus-classified observation received" },
                revision = current.revision + 1
            )
            BonusObservationTransition.CLEARED -> current.copy(
                active = false,
                lastObservedAtMs = maxOf(current.lastObservedAtMs, safeAt),
                lastSource = safeSource,
                lastDetail = safeDetail.ifBlank { "Subsequent non-bonus outcome observed" },
                revision = current.revision + 1
            )
            BonusObservationTransition.UNCHANGED -> current.copy(
                lastObservedAtMs = maxOf(current.lastObservedAtMs, safeAt),
                lastSource = safeSource.ifBlank { current.lastSource },
                lastDetail = safeDetail.ifBlank { current.lastDetail },
                revision = current.revision + 1
            )
            BonusObservationTransition.IGNORED_DISABLED -> current
        }
        publish(next)
        return transition
    }

    private fun publish(value: BonusObservationSnapshot) {
        atomic.set(value)
        mutable.value = value
    }
}
