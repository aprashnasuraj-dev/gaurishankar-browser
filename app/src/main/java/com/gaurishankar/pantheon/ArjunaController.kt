package com.gaurishankar.pantheon

import kotlin.math.min

class BurstDetector(
    private val windowSize: Int = 7,
    private val lossThreshold: Int = 5
) {
    private val losses = BooleanArray(windowSize)
    private var count = 0
    private var next = 0
    private var active = false

    fun observe(loss: Boolean): Boolean {
        losses[next] = loss
        next = (next + 1) % windowSize
        if (count < windowSize) count++
        if (count < windowSize) return false
        val lossCount = losses.count { it }
        val nowActive = lossCount >= lossThreshold
        val triggered = nowActive && !active
        active = nowActive
        return triggered
    }

    fun reset() {
        losses.fill(false)
        count = 0
        next = 0
        active = false
    }
}

class ArjunaBuffer(private val capacity: Int = 100) {
    private companion object { const val MIN_RTP_ROUNDS = 20 }
    private val bets = DoubleArray(capacity)
    private val wins = DoubleArray(capacity)
    private val zeroWins = BooleanArray(capacity)
    private var next = 0
    private var count = 0
    private var totalBet = 0.0
    private var totalWin = 0.0
    private var retainedZeroWins = 0
    private var first20Bet = 0.0
    private var first20Win = 0.0
    private var sessionValidCount = 0
    private var currentLossStreak = 0

    fun addSpin(bet: Double?, win: Double?): Boolean {
        if (bet == null || win == null || bet <= 0.0 || win < 0.0 || !bet.isFinite() || !win.isFinite()) {
            return false
        }
        if (count == capacity) {
            totalBet -= bets[next]
            totalWin -= wins[next]
            if (zeroWins[next]) retainedZeroWins--
        } else count++
        bets[next] = bet
        wins[next] = win
        zeroWins[next] = win == 0.0
        if (zeroWins[next]) retainedZeroWins++
        totalBet += bet
        totalWin += win
        next = (next + 1) % capacity
        if (sessionValidCount < 20) {
            first20Bet += bet
            first20Win += win
        }
        sessionValidCount++
        currentLossStreak = if (win < bet) currentLossStreak + 1 else 0
        return true
    }

    fun reset() {
        bets.fill(0.0)
        wins.fill(0.0)
        zeroWins.fill(false)
        next = 0
        count = 0
        totalBet = 0.0
        totalWin = 0.0
        retainedZeroWins = 0
        first20Bet = 0.0
        first20Win = 0.0
        sessionValidCount = 0
        currentLossStreak = 0
    }

    fun observedRtp(): Double? = if (sessionValidCount > MIN_RTP_ROUNDS && totalBet > 0.0) totalWin / totalBet * 100.0 else null
    fun retainedCount(): Int = count
    fun sessionCount(): Int = sessionValidCount
    fun zeroWinRatePercent(): Double? = if (count > 0) retainedZeroWins.toDouble() / count * 100.0 else null
    fun currentLossStreak(): Int = currentLossStreak
    fun first20Rtp(): Double? = if (sessionValidCount >= 20 && first20Bet > 0.0) first20Win / first20Bet * 100.0 else null

    fun last20Rtp(): Double? {
        if (count < 20) return null
        var bet = 0.0
        var win = 0.0
        val start = (next - 20 + capacity) % capacity
        for (offset in 0 until 20) {
            val index = (start + offset) % capacity
            bet += bets[index]
            win += wins[index]
        }
        return if (bet > 0.0) win / bet * 100.0 else null
    }
}

class CusumDetector(
    private val driftAllowance: Double = 0.05,
    private val threshold: Double = 1.5
) {
    private var negativeScore = 0.0

    fun observe(normalizedReturn: Double, referenceReturn: Double): Boolean {
        val deviation = normalizedReturn - referenceReturn + driftAllowance
        negativeScore = min(0.0, negativeScore + deviation)
        if (-negativeScore >= threshold) {
            negativeScore = 0.0
            return true
        }
        return false
    }

    fun reset() { negativeScore = 0.0 }
}

data class ArjunaAnalysis(
    val accepted: Boolean,
    val burstDetected: Boolean,
    val severeLoss: Boolean,
    val deterioration: Boolean,
    val cusumTriggered: Boolean,
    val validCount: Int,
    val invalidCount: Int
) {
    fun confidenceQuality(): Float = when {
        !accepted -> 0.25f
        severeLoss -> 0.0f
        deterioration || cusumTriggered -> 0.10f
        burstDetected -> 0.20f
        else -> 1.0f
    }
}

class ArjunaController(
    private val stateStore: ShieldStateStore,
    errorSink: (ModuleId, Throwable) -> Unit,
    private val findingSink: (ModuleId, String) -> Unit = { _, _ -> }
) : ShieldModule(ModuleId.ARJUNA, errorSink) {
    private val buffer = ArjunaBuffer(100)
    private val cusum = CusumDetector()
    private val burst = BurstDetector(7, 5)
    private var invalidSpins = 0
    private var latchedHealth = ModuleHealth.ACTIVE

    fun onSpin(event: ShieldEvent): ArjunaAnalysis? = protect {
        val bet = event.bet
        val win = event.win
        if (!event.valid || !buffer.addSpin(bet, win)) {
            invalidSpins++
            publish()
            return@protect ArjunaAnalysis(false, false, false, false, false, buffer.sessionCount(), invalidSpins)
        }

        val acceptedBet = requireNotNull(bet)
        val acceptedWin = requireNotNull(win)
        val burstDetected = burst.observe(acceptedWin < acceptedBet)
        if (burstDetected) {
            findingSink(ModuleId.ARJUNA, "Burst detector observed at least 5 losses within the latest 7 valid games.")
        }

        val rtp = buffer.observedRtp()
        val count = buffer.sessionCount()
        var newFinding = ModuleHealth.ACTIVE
        var message: String? = null
        var severeLoss = false
        var deterioration = false

        if (count > 20 && rtp != null && rtp < 15.0) {
            severeLoss = true
            newFinding = ModuleHealth.CRITICAL
            message = "Session-Risk Warning: observed RTP is below 15% after $count valid spins."
        }

        if (count >= 40) {
            val first = buffer.first20Rtp()
            val last = buffer.last20Rtp()
            if (first != null && last != null && first - last > 25.0) {
                deterioration = true
                newFinding = maxHealth(newFinding, ModuleHealth.WARNING)
                message = message ?: "Strong deterioration: last 20 spins are over 25 percentage points below the first 20."
            }
        }

        val cusumTriggered = cusum.observe(acceptedWin / acceptedBet, 0.965)
        if (cusumTriggered) {
            newFinding = maxHealth(newFinding, ModuleHealth.WARNING)
            message = message ?: "Sustained negative return drift detected by CUSUM."
        }

        latchedHealth = maxHealth(latchedHealth, newFinding)
        publish(message)
        ArjunaAnalysis(
            accepted = true,
            burstDetected = burstDetected,
            severeLoss = severeLoss,
            deterioration = deterioration,
            cusumTriggered = cusumTriggered,
            validCount = count,
            invalidCount = invalidSpins
        )
    }

    fun resetForJourney() {
        buffer.reset()
        cusum.reset()
        burst.reset()
        invalidSpins = 0
        latchedHealth = ModuleHealth.ACTIVE
        resetBreaker()
    }

    fun observedRtp(): Double? = buffer.observedRtp()
    fun validCount(): Int = buffer.sessionCount()
    fun retainedCount(): Int = buffer.retainedCount()
    fun invalidCount(): Int = invalidSpins

    override fun onBypassed() {
        latchedHealth = ModuleHealth.WARNING
        stateStore.setModule(ModuleId.ARJUNA, ModuleHealth.WARNING)
    }

    private fun publish(message: String? = null) {
        stateStore.arjuna(
            rtp = buffer.observedRtp(),
            valid = buffer.sessionCount(),
            invalid = invalidSpins,
            zeroWinRatePercent = buffer.zeroWinRatePercent(),
            currentLossStreak = buffer.currentLossStreak(),
            health = latchedHealth,
            message = message
        )
    }

    private fun maxHealth(a: ModuleHealth, b: ModuleHealth): ModuleHealth =
        if (a.ordinal >= b.ordinal) a else b
}
