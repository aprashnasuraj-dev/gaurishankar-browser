package com.gaurishankar.pantheon.shield

/**
 * Observational financial and outcome-sequence analysis; never changes game outcomes.
 *
 * Financial samples and low-confidence categorical outcomes are deliberately separated. A DOM-only
 * WIN/LOSS observation may contribute to a loss-streak warning, but it can never create a synthetic
 * wager, alter RTP, or satisfy a proof-bearing round requirement.
 */
class Lakshmi(private val logFinding: (String) -> Unit = {}, private val capacity: Int = 100) {
    private val bets = DoubleArray(capacity)
    private val wins = DoubleArray(capacity)
    private val outcomes = BooleanArray(capacity)
    private val bonuses = BooleanArray(capacity)
    private val financial = BooleanArray(capacity)
    private var count = 0
    private var financialCount = 0
    private var next = 0
    private var totalBet = 0.0
    private var totalWin = 0.0
    private var bonusCount = 0
    private var lossStreak = 0

    fun observe(bet: Double?, win: Double?, explicitWin: Boolean?, bonusHint: Boolean): LakshmiFinding? {
        val validAmounts = bet != null && win != null && bet.isFinite() && win.isFinite() && bet > 0.0 && win >= 0.0
        if (!validAmounts && explicitWin == null) return null

        val didWin = explicitWin ?: (win!! > 0.0)
        if (count == capacity) {
            if (financial[next]) {
                totalBet -= bets[next]
                totalWin -= wins[next]
                financialCount--
            }
            if (bonuses[next]) bonusCount--
        } else {
            count++
        }

        financial[next] = validAmounts
        bets[next] = if (validAmounts) bet!! else 0.0
        wins[next] = if (validAmounts) win!! else 0.0
        outcomes[next] = didWin
        bonuses[next] = bonusHint
        if (validAmounts) {
            totalBet += bet!!
            totalWin += win!!
            financialCount++
        }
        if (bonusHint) bonusCount++
        next = (next + 1) % capacity

        lossStreak = if (didWin) 0 else lossStreak + 1
        val lastSeven = recentOutcomes(7)
        val burst = lastSeven.size == 7 && lastSeven.count { !it } >= 5
        val rtp = if (financialCount > MIN_RTP_ROUNDS && totalBet > 0.0) totalWin / totalBet * 100.0 else null

        // A short-session RTP threshold is not a fairness test. The severe flag is only a
        // user-protection signal for a sustained observed loss sequence.
        val sustainedLoss = lossStreak >= 10
        if (burst) logFinding("LAKSHMI observational loss burst: at least 5 losses in 7 known outcomes")
        if (sustainedLoss) logFinding("LAKSHMI user-protection warning: sustained loss sequence of $lossStreak observations")

        return LakshmiFinding(
            validRounds = financialCount,
            observedRtpPercent = rtp,
            bonusRatePercent = if (count > 0) bonusCount * 100.0 / count else null,
            currentLossStreak = lossStreak,
            burst5Of7 = burst,
            severeLoss = sustainedLoss,
            quality = when {
                sustainedLoss -> 0.12f
                burst || lossStreak >= 6 -> 0.35f
                count < 7 -> 0.72f
                else -> 0.94f
            }
        )
    }

    fun reset() {
        bets.fill(0.0)
        wins.fill(0.0)
        outcomes.fill(false)
        bonuses.fill(false)
        financial.fill(false)
        count = 0
        financialCount = 0
        next = 0
        totalBet = 0.0
        totalWin = 0.0
        bonusCount = 0
        lossStreak = 0
    }

    private companion object {
        const val MIN_RTP_ROUNDS = 20
    }

    private fun recentOutcomes(limit: Int): List<Boolean> {
        val n = minOf(count, limit)
        return List(n) { index -> outcomes[(next - n + index + capacity) % capacity] }
    }
}
