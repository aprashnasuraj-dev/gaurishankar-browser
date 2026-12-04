import com.gaurishankar.pantheon.proofshield.evasion.*
import kotlin.math.sin

private fun check(value: Boolean, message: String) { if (!value) error(message) }

fun main() {
    val graph = ProviderIdentityGraph()
    val first = graph.observe(ProviderObservation("journey-1", "https://provider-a.example/game", gameId="game-7", rulesVersion="r1", scriptFingerprint="script-x", timestampMs=1))
    val rotated = graph.observe(ProviderObservation("journey-1", "https://provider-b.example/spin", redirectFromUrl="https://provider-a.example/lobby", gameId="game-7", rulesVersion="r1", scriptFingerprint="script-x", timestampMs=2))
    check(first.providerId == rotated.providerId, "rotated endpoint split provider identity")
    check(rotated.endpointRotated && "provider-b.example" in graph.hosts(first.providerId), "endpoint rotation not detected")
    check(rotated.identityScore >= 3, "endpoint rotation lacked supporting identity evidence")

    val comparator = SemanticConfigComparator()
    val base = SemanticConfigSnapshot("1", mapOf(
        "paytable" to mapOf("rtp" to 0.965, "maxWin" to 1000),
        "reels" to mapOf("weights" to listOf(1,2,3)),
        "ui" to mapOf("label" to "Game", "theme" to "dark"),
        "timestamp" to 100
    ))
    val padded = SemanticConfigSnapshot("1b", mapOf(
        "paytable" to mapOf("rtp" to 0.9650, "maxWin" to 1000.0),
        "reels" to mapOf("weights" to listOf(1,2,3)),
        "ui" to mapOf("label" to "Renamed", "theme" to "light"),
        "timestamp" to 999,
        "padding" to "ignored-noise"
    ))
    val paddedDiff = comparator.compare(base, padded)
    check(paddedDiff.highestImpact == SemanticImpact.COSMETIC && paddedDiff.changedPaths.isEmpty(), "schema padding created a semantic alert")
    val manipulated = SemanticConfigSnapshot("2", base.values + ("paytable" to mapOf("rtp" to 0.90, "maxWin" to 700)))
    val financial = comparator.compare(base, manipulated)
    check(financial.highestImpact == SemanticImpact.FINANCIAL && financial.changedPaths.isNotEmpty(), "payout-affecting schema change missed")

    val cleanDrift = SequentialDriftDetector()
    var cleanSignal: DriftSignal? = null
    repeat(180) { index -> cleanSignal = cleanDrift.observe(1.0 + sin(index.toDouble()) * 0.002) ?: cleanSignal }
    check(cleanSignal == null, "clean timing fixture produced a drift alert")
    val drift = SequentialDriftDetector()
    var driftSignal: DriftSignal? = null
    repeat(100) { index -> drift.observe(1.0 + sin(index.toDouble()) * 0.002) }
    repeat(80) { index -> driftSignal = drift.observe(1.0 + index * 0.006) ?: driftSignal }
    check(driftSignal != null && driftSignal!!.relativeShift >= 0.05, "gradual drift was not detected")

    val consistency = SettlementConsistency()
    val cleanSettlement = consistency.evaluate(SettlementObservation("round-clean", uiWin=4.0, networkWin=4.0, balanceBefore=100.0, balanceAfter=102.0, bet=2.0))
    check(cleanSettlement.consistent && cleanSettlement.severity == ConsistencySeverity.NONE, "clean settlement produced a mismatch")
    val mismatch = consistency.evaluate(SettlementObservation("round-bad", uiWin=5.0, networkWin=4.0, balanceBefore=100.0, balanceAfter=101.0, bet=2.0))
    check(!mismatch.consistent && mismatch.severity == ConsistencySeverity.CRITICAL, "settlement mismatch was not detected")
    check(setOf("ui_network_win_mismatch", "network_balance_mismatch").all { it in mismatch.mismatches }, "consistency triangle missed an edge")

    val model = StateConditionedDistributionModel()
    val baseState = OutcomeState("v1", "base", "reels-a", "standard")
    val bonusState = OutcomeState("v1", "bonus", "reels-bonus", "standard")
    repeat(100) { index -> model.observe(baseState, listOf(if (index % 2 == 0) "A" else "B")) }
    repeat(100) { model.observe(bonusState, listOf("A")) }
    val baseClean = model.assessment(baseState, mapOf("A" to 0.5, "B" to 0.5))
    val bonusClean = model.assessment(bonusState, mapOf("A" to 1.0))
    check(baseClean.sufficient && !baseClean.incompatible, "clean base distribution rejected")
    check(bonusClean.sufficient && !bonusClean.incompatible, "bonus state contaminated base model")
    repeat(150) { model.observe(baseState, listOf("A")) }
    val baseManipulated = model.assessment(baseState, mapOf("A" to 0.5, "B" to 0.5))
    check(baseManipulated.incompatible, "state-conditioned distribution manipulation missed")

    val registry = PredictiveLeakageRegistry()
    val plan = PredictiveLeakagePlan("leak-plan", "model-hash", "features-hash", 0.5, 1, 250, 1000, minimumSamples=200)
    registry.register(plan)
    check(!registry.recordPrediction("leak-plan", 1, 0.9, 1200, 1100), "post-commitment prediction accepted")
    for (round in 1L..250L) {
        val outcome = round % 2L == 0L
        val probability = if (outcome) 0.9 else 0.1
        check(registry.recordPrediction("leak-plan", round, probability, 1000 + round * 10, 1005 + round * 10), "valid preregistered prediction rejected")
        check(registry.recordOutcome("leak-plan", round, outcome, 1010 + round * 10), "valid outcome rejected")
    }
    val leakage = registry.assess("leak-plan")
    check(leakage.sufficient && leakage.predictiveLeakage && leakage.lift > 0.20, "synthetic predictive leakage missed")

    val cleanRegistry = PredictiveLeakageRegistry()
    cleanRegistry.register(plan.copy(planId="clean-plan"))
    for (round in 1L..250L) {
        val outcome = round % 2L == 0L
        cleanRegistry.recordPrediction("clean-plan", round, 0.5, 1000 + round*10, 1005 + round*10)
        cleanRegistry.recordOutcome("clean-plan", round, outcome, 1010 + round*10)
    }
    val noLeak = cleanRegistry.assess("clean-plan")
    check(noLeak.sufficient && !noLeak.predictiveLeakage, "baseline predictions produced a false leakage alert")

    println("OPERATOR_EVASION PASS rotation=${rotated.endpointRotated} financial=${financial.highestImpact} drift=${driftSignal!!.direction} settlement=${mismatch.mismatches.size} tv=${"%.3f".format(baseManipulated.totalVariation)} lift=${"%.3f".format(leakage.lift)}")
}
