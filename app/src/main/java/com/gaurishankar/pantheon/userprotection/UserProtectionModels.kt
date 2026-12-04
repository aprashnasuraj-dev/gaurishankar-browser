package com.gaurishankar.pantheon.userprotection

data class ProtectionSettings(
    val sessionLimitMinutes: Int = 60,
    val lossLimit: Double = 0.0,
    val coolOffMinutes: Int = 15,
    val neutralUrl: String = "https://www.google.com"
) {
    fun sanitized() = copy(
        sessionLimitMinutes = sessionLimitMinutes.coerceIn(0, 24 * 60),
        lossLimit = lossLimit.coerceIn(0.0, 1_000_000_000.0),
        coolOffMinutes = coolOffMinutes.coerceIn(1, 7 * 24 * 60),
        neutralUrl = neutralUrl.take(4096).ifBlank { "about:blank" }
    )
}

enum class ProtectionActionCode { SESSION_LIMIT, LOSS_LIMIT, USER_PAUSE, COOL_OFF_ACTIVE }

data class ProtectionAction(
    val code: ProtectionActionCode,
    val title: String,
    val explanation: String,
    val nextAction: String,
    val shouldCloseGame: Boolean,
    val neutralUrl: String,
    val exportRecommended: Boolean,
    val coolOffUntilMs: Long
)

data class ProtectionSnapshot(
    val sessionStartedAtMs: Long,
    val sessionDurationMs: Long,
    val totalBet: Double,
    val totalWin: Double,
    val netLoss: Double,
    val coolOffUntilMs: Long,
    val coolingOff: Boolean,
    val settings: ProtectionSettings
)
