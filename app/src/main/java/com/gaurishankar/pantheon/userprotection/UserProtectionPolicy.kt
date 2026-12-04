package com.gaurishankar.pantheon.userprotection

class UserProtectionPolicy(
    settings: ProtectionSettings = ProtectionSettings(),
    private var sessionStartedAtMs: Long = System.currentTimeMillis()
) {
    private var settings = settings.sanitized()
    private var totalBet = 0.0
    private var totalWin = 0.0
    private var coolOffUntilMs = 0L
    private var sessionLimitTriggered = false
    private var lossLimitTriggered = false

    @Synchronized fun updateSettings(value: ProtectionSettings) { settings = value.sanitized() }
    @Synchronized fun settings(): ProtectionSettings = settings

    @Synchronized fun recordRound(bet: Double, win: Double, nowMs: Long): ProtectionAction? {
        if (bet.isFinite() && bet > 0.0) totalBet += bet
        if (win.isFinite() && win > 0.0) totalWin += win
        val now = normalizeNow(nowMs)
        val limit = settings.lossLimit
        if (!lossLimitTriggered && limit > 0.0 && netLoss() >= limit) {
            lossLimitTriggered = true
            return activateCoolOff(ProtectionActionCode.LOSS_LIMIT, now,
                "Loss limit reached",
                "Your recorded session loss reached ${formatMoney(netLoss())}, meeting the limit of ${formatMoney(limit)}. This is a user-risk warning, not proof of operator manipulation.",
                "Pause the session, review the evidence, and do not resume until the cool-off ends.")
        }
        return evaluateTime(now)
    }

    @Synchronized fun evaluateTime(nowMs: Long): ProtectionAction? {
        val now = normalizeNow(nowMs)
        val limitMinutes = settings.sessionLimitMinutes
        if (!sessionLimitTriggered && limitMinutes > 0 && now - sessionStartedAtMs >= limitMinutes * 60_000L) {
            sessionLimitTriggered = true
            return activateCoolOff(ProtectionActionCode.SESSION_LIMIT, now,
                "Session time limit reached",
                "This session has reached your ${limitMinutes}-minute time limit.",
                "Pause, leave the game page, and review your session before deciding what to do next.")
        }
        return null
    }

    @Synchronized fun pause(nowMs: Long, reason: String = "User requested pause"): ProtectionAction = activateCoolOff(
        ProtectionActionCode.USER_PAUSE, normalizeNow(nowMs), "Session paused", reason.take(240),
        "The game page will close and the browser will return to a neutral page."
    )

    @Synchronized fun navigationAllowed(url: String, nowMs: Long): Boolean {
        val now = normalizeNow(nowMs)
        if (now >= coolOffUntilMs) return true
        val target = url.trim()
        return target == settings.neutralUrl || target.startsWith("about:") || target == ""
    }

    @Synchronized fun coolingOff(nowMs: Long): Boolean = normalizeNow(nowMs) < coolOffUntilMs

    @Synchronized fun snapshot(nowMs: Long): ProtectionSnapshot {
        val now = normalizeNow(nowMs)
        return ProtectionSnapshot(sessionStartedAtMs, (now - sessionStartedAtMs).coerceAtLeast(0L), totalBet, totalWin, netLoss(), coolOffUntilMs, now < coolOffUntilMs, settings)
    }

    @Synchronized fun resetSession(nowMs: Long) {
        sessionStartedAtMs = normalizeNow(nowMs)
        totalBet = 0.0; totalWin = 0.0; sessionLimitTriggered = false; lossLimitTriggered = false
    }

    private fun activateCoolOff(code: ProtectionActionCode, now: Long, title: String, explanation: String, nextAction: String): ProtectionAction {
        coolOffUntilMs = maxOf(coolOffUntilMs, now + settings.coolOffMinutes * 60_000L)
        return ProtectionAction(code, title, explanation, nextAction, true, settings.neutralUrl, true, coolOffUntilMs)
    }
    private fun netLoss(): Double = (totalBet - totalWin).coerceAtLeast(0.0)
    private fun normalizeNow(value: Long): Long = if (value > 0L) value else System.currentTimeMillis()
    private fun formatMoney(value: Double): String = "%.2f".format(java.util.Locale.US, value)
}
