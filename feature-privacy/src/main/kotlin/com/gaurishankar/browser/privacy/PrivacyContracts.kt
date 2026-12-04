package com.gaurishankar.browser.privacy

data class PrivacyReceipt(
    val origin: String,
    val trackersBlocked: Int,
    val grantedPermissions: Set<String>,
    val activeExceptions: Set<String>,
    val recordedAtEpochMs: Long,
)

data class TrustSignals(
    val https: Boolean,
    val trackersBlocked: Int,
    val grantedPermissionCount: Int,
    val activeExceptionCount: Int,
)

object TrustScoreCalculator {
    fun score(signals: TrustSignals): Int {
        var score = if (signals.https) 70 else 35
        score += signals.trackersBlocked.coerceIn(0, 20)
        score -= signals.grantedPermissionCount.coerceIn(0, 10) * 2
        score -= signals.activeExceptionCount.coerceIn(0, 10) * 3
        return score.coerceIn(0, 100)
    }
}
