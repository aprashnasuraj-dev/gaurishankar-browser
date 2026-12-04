import com.gaurishankar.pantheon.userprotection.*
import com.gaurishankar.pantheon.proofshield.ProofGrade

private fun check(value: Boolean, message: String) { if (!value) error(message) }

fun main() {
    val policy = UserProtectionPolicy(ProtectionSettings(sessionLimitMinutes=0, lossLimit=10.0, coolOffMinutes=15, neutralUrl="https://neutral.invalid"), sessionStartedAtMs=1_000L)
    check(policy.recordRound(4.0, 0.0, 2_000L) == null, "loss action fired too early")
    val breach = policy.recordRound(7.0, 0.0, 3_000L)
    check(breach != null && breach!!.code == ProtectionActionCode.LOSS_LIMIT, "loss-limit breach not detected")
    check(breach!!.shouldCloseGame && breach.neutralUrl == "https://neutral.invalid", "loss action did not close to neutral page")
    check(breach!!.exportRecommended && "not proof of operator manipulation" in breach.explanation, "loss warning confused user risk with integrity")
    check(!policy.navigationAllowed("https://game.invalid", 4_000L), "game navigation allowed during cool-off")
    check(policy.navigationAllowed("https://neutral.invalid", 4_000L), "neutral page blocked during cool-off")
    val snapshot = policy.snapshot(4_000L)
    check(snapshot.coolingOff && snapshot.netLoss == 11.0, "protection snapshot incorrect")

    val timePolicy = UserProtectionPolicy(ProtectionSettings(sessionLimitMinutes=1, lossLimit=0.0, coolOffMinutes=5), sessionStartedAtMs=10_000L)
    check(timePolicy.evaluateTime(69_999L) == null, "session warning fired before limit")
    val timeAction = timePolicy.evaluateTime(70_000L)
    check(timeAction != null && timeAction!!.code == ProtectionActionCode.SESSION_LIMIT, "session limit not detected")
    check(timePolicy.evaluateTime(80_000L) == null, "session limit warning repeated")

    val pause = UserProtectionPolicy(ProtectionSettings(sessionLimitMinutes=0)).pause(1_000L, "Fixture pause")
    check(pause.code == ProtectionActionCode.USER_PAUSE && pause.shouldCloseGame, "manual pause did not close game")

    val settlement = FindingExplainer.explain("settlement_mismatch", ProofGrade.P2_INCOMPATIBILITY)
    check(settlement.exportRecommended && settlement.safeNextAction.contains("Stop", ignoreCase=true), "settlement explanation lacks safe action")
    val timing = FindingExplainer.explain("timing_anomaly", ProofGrade.P1_OBSERVATION)
    check(!timing.exportRecommended && timing.explanation.contains("does not prove"), "timing explanation overclaims")

    println("USER_PROTECTION PASS loss=${snapshot.netLoss} coolOffUntil=${snapshot.coolOffUntilMs} session=${timeAction!!.code}")
}
