package com.gaurishankar.pantheon.proofshield.evasion

enum class ConsistencySeverity { NONE, OBSERVATION, CRITICAL }

data class SettlementObservation(
    val roundId: String,
    val uiWin: Double?,
    val networkWin: Double?,
    val balanceBefore: Double?,
    val balanceAfter: Double?,
    val bet: Double?,
    val fees: Double = 0.0,
    val bonusCredit: Double = 0.0
)

data class SettlementConsistencyResult(
    val consistent: Boolean,
    val severity: ConsistencySeverity,
    val mismatches: Set<String>,
    val expectedBalanceAfter: Double?
)

class SettlementConsistency(private val tolerance: Double = 0.01) {
    fun evaluate(value: SettlementObservation): SettlementConsistencyResult {
        val mismatches = linkedSetOf<String>()
        if (value.roundId.isBlank()) mismatches += "round_id_missing"
        if (value.uiWin != null && value.networkWin != null && !close(value.uiWin, value.networkWin)) mismatches += "ui_network_win_mismatch"
        val expectedAfter = if (listOf(value.balanceBefore, value.networkWin, value.bet).all { it != null }) {
            value.balanceBefore!! - value.bet!! + value.networkWin!! - value.fees + value.bonusCredit
        } else null
        if (expectedAfter != null && value.balanceAfter != null && !close(expectedAfter, value.balanceAfter)) mismatches += "network_balance_mismatch"
        val critical = mismatches.any { it.endsWith("mismatch") }
        val severity = when { critical -> ConsistencySeverity.CRITICAL; mismatches.isNotEmpty() -> ConsistencySeverity.OBSERVATION; else -> ConsistencySeverity.NONE }
        return SettlementConsistencyResult(mismatches.isEmpty(), severity, mismatches, expectedAfter)
    }
    private fun close(left: Double, right: Double): Boolean = kotlin.math.abs(left - right) <= tolerance
}
