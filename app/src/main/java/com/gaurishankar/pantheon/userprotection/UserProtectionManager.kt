package com.gaurishankar.pantheon.userprotection

import android.content.Context

class UserProtectionManager(context: Context) {
    private val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val policy = UserProtectionPolicy(load())

    @Synchronized fun update(settings: ProtectionSettings) {
        val value = settings.sanitized()
        preferences.edit()
            .putInt("session_minutes", value.sessionLimitMinutes)
            .putLong("loss_limit_bits", java.lang.Double.doubleToRawLongBits(value.lossLimit))
            .putInt("cooloff_minutes", value.coolOffMinutes)
            .putString("neutral_url", value.neutralUrl)
            .apply()
        policy.updateSettings(value)
    }
    fun recordRound(bet: Double, win: Double, nowMs: Long) = refreshed { policy.recordRound(bet, win, nowMs) }
    fun evaluateTime(nowMs: Long) = refreshed { policy.evaluateTime(nowMs) }
    fun pause(nowMs: Long, reason: String) = refreshed { policy.pause(nowMs, reason) }
    fun navigationAllowed(url: String, nowMs: Long) = refreshed { policy.navigationAllowed(url, nowMs) }
    fun snapshot(nowMs: Long) = refreshed { policy.snapshot(nowMs) }
    fun settings() = refreshed { policy.settings() }

    @Synchronized private fun <T> refreshed(block: () -> T): T {
        policy.updateSettings(load())
        return block()
    }

    private fun load() = ProtectionSettings(
        sessionLimitMinutes = preferences.getInt("session_minutes", 60),
        lossLimit = java.lang.Double.longBitsToDouble(preferences.getLong("loss_limit_bits", java.lang.Double.doubleToRawLongBits(0.0))),
        coolOffMinutes = preferences.getInt("cooloff_minutes", 15),
        neutralUrl = preferences.getString("neutral_url", "https://www.google.com").orEmpty()
    ).sanitized()
    companion object { private const val PREFS = "pantheon_user_protection" }
}
