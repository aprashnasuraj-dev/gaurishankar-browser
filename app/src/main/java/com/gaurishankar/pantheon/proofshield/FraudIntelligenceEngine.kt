package com.gaurishankar.pantheon.proofshield

import com.gaurishankar.pantheon.ShieldEvent
import com.gaurishankar.pantheon.proofshield.evasion.ConsistencySeverity
import com.gaurishankar.pantheon.proofshield.evasion.ProviderIdentityGraph
import com.gaurishankar.pantheon.proofshield.evasion.ProviderObservation
import com.gaurishankar.pantheon.proofshield.evasion.SemanticConfigComparator
import com.gaurishankar.pantheon.proofshield.evasion.SemanticConfigSnapshot
import com.gaurishankar.pantheon.proofshield.evasion.SemanticImpact
import com.gaurishankar.pantheon.proofshield.evasion.SettlementConsistency
import com.gaurishankar.pantheon.proofshield.evasion.SettlementObservation
import java.net.URI
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.LinkedHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

enum class IntelligenceSeverity { INFORMATION, OBSERVATION, WARNING, CRITICAL }

data class IntelligenceFinding(
    val code: String,
    val severity: IntelligenceSeverity,
    val proofGrade: ProofGrade,
    val title: String,
    val explanation: String,
    val evidence: Set<String>,
    val roundId: String = "",
    val timestampMs: Long = System.currentTimeMillis()
)

data class FraudIntelligenceSnapshot(
    val providerId: String,
    val providerHost: String,
    val providerIdentityChanges: Int,
    val financialConfigChanges: Int,
    val randomnessConfigChanges: Int,
    val completeRounds: Long,
    val settlementChecks: Long,
    val settlementConflicts: Long,
    val adaptiveStateSamples: Map<String, Int>,
    val lastFinding: IntelligenceFinding?
)

/**
 * Runtime integration of identity, semantic configuration, settlement, and state-conditioned math.
 * It is provider-neutral and follows every navigated URL; unsupported evidence is labeled as such.
 */
class FraudIntelligenceEngine(
    private val providerGraph: ProviderIdentityGraph = ProviderIdentityGraph(),
    private val configComparator: SemanticConfigComparator = SemanticConfigComparator(),
    private val settlementConsistency: SettlementConsistency = SettlementConsistency(),
    private val adaptiveRtp: AdaptiveRtpDetector = AdaptiveRtpDetector()
) {
    private val configBaselines = object : LinkedHashMap<String, SemanticConfigSnapshot>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SemanticConfigSnapshot>?): Boolean = size > 128
    }
    private var providerId = "unknown"
    private var providerHost = ""
    private var providerIdentityChanges = 0
    private var financialConfigChanges = 0
    private var randomnessConfigChanges = 0
    private var completeRounds = 0L
    private var settlementChecks = 0L
    private var settlementConflicts = 0L
    private var previousRound: RoundFact? = null
    private var cumulativeNetLoss = 0.0
    private var lastFinding: IntelligenceFinding? = null

    @Synchronized
    fun observeNavigation(event: ShieldEvent, journeyId: String): List<IntelligenceFinding> {
        if (event.url.isBlank()) return emptyList()
        val result = runCatching {
            providerGraph.observe(
                ProviderObservation(
                    journeyId = journeyId,
                    url = event.url,
                    gameId = "",
                    rulesVersion = event.rulesVersion,
                    timestampMs = event.timestampMs
                )
            )
        }.getOrNull() ?: return emptyList()
        val findings = mutableListOf<IntelligenceFinding>()
        if (providerId != "unknown" && result.providerId != providerId && result.host != providerHost) {
            providerIdentityChanges++
            findings += IntelligenceFinding(
                code = "provider_identity_context_changed",
                severity = IntelligenceSeverity.OBSERVATION,
                proofGrade = ProofGrade.P1_OBSERVATION,
                title = "Provider identity context changed",
                explanation = "The active page moved to a different host/identity cluster. This can be legitimate redirection or white-label hosting; verify provenance before calling it counterfeit.",
                evidence = result.evidence + setOf("host=${result.host}", "identityScore=${result.identityScore}")
            )
        } else if (result.endpointRotated) {
            providerIdentityChanges++
            findings += IntelligenceFinding(
                code = "provider_endpoint_rotated",
                severity = IntelligenceSeverity.OBSERVATION,
                proofGrade = ProofGrade.P1_OBSERVATION,
                title = "Provider endpoint rotated",
                explanation = "A new endpoint was correlated with the existing provider identity. Rotation alone is not evidence of counterfeiting.",
                evidence = result.evidence + "new_host=${result.host}"
            )
        }
        providerId = result.providerId
        providerHost = result.host
        return remember(findings)
    }

    @Synchronized
    fun observeDecoded(event: ShieldEvent, decoded: DecodedPayload, journeyId: String): List<IntelligenceFinding> {
        val structured = decoded.structured as? Map<*, *> ?: return emptyList()
        if (!looksLikeConfiguration(event, structured)) return emptyList()
        val clean = toStringMap(structured)
        val key = "$providerId|${normalizedPath(event.url)}"
        val version = event.rulesVersion.ifBlank { findString(clean, setOf("rulesversion", "paytableversion", "mathversion", "version")) }
        val current = SemanticConfigSnapshot(version, clean)
        val baseline = configBaselines[key]
        configBaselines[key] = current
        if (baseline == null) return emptyList()
        val diff = configComparator.compare(baseline, current)
        if (!diff.changed || diff.changedPaths.isEmpty()) return emptyList()
        val finding = when (diff.highestImpact) {
            SemanticImpact.FINANCIAL -> {
                financialConfigChanges++
                IntelligenceFinding(
                    code = "financial_configuration_changed",
                    severity = IntelligenceSeverity.WARNING,
                    proofGrade = ProofGrade.P2_INCOMPATIBILITY,
                    title = "Financial game configuration changed",
                    explanation = "Payout, wager, multiplier, fee, or paytable-related fields changed during the observed journey. Preserve both versions and verify whether the game/version transition was disclosed.",
                    evidence = diff.changedPaths.take(24).toSet()
                )
            }
            SemanticImpact.RANDOMNESS -> {
                randomnessConfigChanges++
                IntelligenceFinding(
                    code = "randomness_configuration_changed",
                    severity = IntelligenceSeverity.WARNING,
                    proofGrade = ProofGrade.P2_INCOMPATIBILITY,
                    title = "Randomness/reel configuration changed",
                    explanation = "Reel, weight, probability, RNG, or symbol-table fields changed. This is an incompatibility finding; a signed provider manifest is required for a cryptographic conclusion.",
                    evidence = diff.changedPaths.take(24).toSet()
                )
            }
            SemanticImpact.BEHAVIORAL -> IntelligenceFinding(
                code = "behavioral_configuration_changed",
                severity = IntelligenceSeverity.OBSERVATION,
                proofGrade = ProofGrade.P1_OBSERVATION,
                title = "Feature or mode configuration changed",
                explanation = "Bonus, mode, or feature-state fields changed. Compare only rounds from the same exact state before performing statistical tests.",
                evidence = diff.changedPaths.take(24).toSet()
            )
            else -> return emptyList()
        }
        return remember(listOf(finding))
    }

    @Synchronized
    fun observeRound(fact: RoundFact): List<IntelligenceFinding> {
        completeRounds++
        val findings = mutableListOf<IntelligenceFinding>()
        val prior = previousRound
        val betIncreased = prior != null && prior.bet > 0.0 && fact.bet >= prior.bet * 1.50
        cumulativeNetLoss += fact.bet - fact.win
        val lossChasing = cumulativeNetLoss > max(5.0 * fact.bet, 0.0) && betIncreased
        val state = when {
            lossChasing -> "loss_chase"
            betIncreased -> "bet_increase"
            else -> "baseline"
        }
        adaptiveRtp.observe(state, fact.bet, fact.win)?.let { signal ->
            findings += IntelligenceFinding(
                code = "state_conditioned_payout_shift",
                severity = if (signal.repeatedBreaches >= 3) IntelligenceSeverity.WARNING else IntelligenceSeverity.OBSERVATION,
                proofGrade = ProofGrade.P2_INCOMPATIBILITY,
                title = "State-conditioned payout shift",
                explanation = "Payout behavior differs after a pre-outcome user state such as a large bet increase or loss-chasing condition. The test is conservative and requires at least 100 complete rounds in each compared state; it indicates incompatibility, not intent.",
                evidence = setOf(
                    "state=${signal.state}",
                    "baselineSamples=${signal.baselineSamples}",
                    "stateSamples=${signal.stateSamples}",
                    "zeroWinShift=${"%.4f".format(signal.zeroWinShift)}",
                    "cappedReturnShift=${"%.4f".format(signal.cappedReturnShift)}",
                    "z=${"%.3f".format(signal.zScore)}"
                ),
                roundId = fact.roundId,
                timestampMs = fact.timestampMs
            )
        }

        settlementChecks++
        val settlement = settlementConsistency.evaluate(
            SettlementObservation(
                roundId = fact.roundId,
                uiWin = fact.win,
                networkWin = fact.win,
                balanceBefore = fact.balanceBefore,
                balanceAfter = fact.balanceAfter,
                bet = fact.bet
            )
        )
        if (settlement.severity == ConsistencySeverity.CRITICAL) {
            settlementConflicts++
            findings += IntelligenceFinding(
                code = "settlement_balance_conflict",
                severity = IntelligenceSeverity.CRITICAL,
                proofGrade = ProofGrade.P3_CAUSAL,
                title = "Settlement or balance conflict",
                explanation = "The captured wager, payout, and balance transition do not reconcile within tolerance. This same-round arithmetic conflict is stronger evidence than a short losing streak.",
                evidence = settlement.mismatches + setOf("expectedBalanceAfter=${settlement.expectedBalanceAfter}"),
                roundId = fact.roundId,
                timestampMs = fact.timestampMs
            )
        }

        verifyCommitment(fact)?.let(findings::add)
        previousRound = fact
        return remember(findings)
    }

    @Synchronized fun snapshot(): FraudIntelligenceSnapshot = FraudIntelligenceSnapshot(
        providerId = providerId,
        providerHost = providerHost,
        providerIdentityChanges = providerIdentityChanges,
        financialConfigChanges = financialConfigChanges,
        randomnessConfigChanges = randomnessConfigChanges,
        completeRounds = completeRounds,
        settlementChecks = settlementChecks,
        settlementConflicts = settlementConflicts,
        adaptiveStateSamples = adaptiveRtp.sampleCounts(),
        lastFinding = lastFinding
    )

    @Synchronized fun reset() {
        configBaselines.clear()
        providerId = "unknown"
        providerHost = ""
        previousRound = null
        cumulativeNetLoss = 0.0
        adaptiveRtp.reset()
        lastFinding = null
    }

    private fun verifyCommitment(fact: RoundFact): IntelligenceFinding? {
        if (fact.commitment.isBlank() || fact.reveal.isBlank()) return null
        val normalizedCommitment = fact.commitment.lowercase().removePrefix("0x")
        val direct = sha256(fact.reveal)
        if (normalizedCommitment == direct) {
            return IntelligenceFinding(
                code = "generic_commitment_verified",
                severity = IntelligenceSeverity.INFORMATION,
                proofGrade = ProofGrade.P4_CRYPTOGRAPHIC,
                title = "Round commitment verified",
                explanation = "The observed commitment equals SHA-256 of the revealed value. This verifies that specific commitment relation, not the fairness of the provider's complete outcome mapping.",
                evidence = setOf("algorithm=SHA-256", "commitment=$normalizedCommitment"),
                roundId = fact.roundId,
                timestampMs = fact.timestampMs
            )
        }
        return IntelligenceFinding(
            code = "commitment_scheme_unverified",
            severity = IntelligenceSeverity.OBSERVATION,
            proofGrade = ProofGrade.P1_OBSERVATION,
            title = "Commitment scheme could not be verified",
            explanation = "Commitment and reveal fields were observed, but the generic SHA-256(reveal) relation did not match. A provider-specific signed adapter is required before treating this as a cryptographic mismatch.",
            evidence = setOf("commitment_present", "reveal_present", "provider_adapter_required"),
            roundId = fact.roundId,
            timestampMs = fact.timestampMs
        )
    }

    private fun remember(findings: List<IntelligenceFinding>): List<IntelligenceFinding> {
        if (findings.isNotEmpty()) lastFinding = findings.last()
        return findings
    }

    private fun looksLikeConfiguration(event: ShieldEvent, map: Map<*, *>): Boolean {
        if (event.category in setOf("CONFIG", "PAYTABLE") || event.type == "config_snapshot") return true
        val keys = map.keys.map { normalize(it.toString()) }.toSet()
        return keys.any { key -> CONFIG_TOKENS.any(key::contains) }
    }

    private fun toStringMap(input: Map<*, *>): Map<String, Any?> = input.entries.associate { it.key.toString().take(160) to normalizeTree(it.value, 0) }
    private fun normalizeTree(value: Any?, depth: Int): Any? = when {
        depth > 8 -> "<depth-limit>"
        value is Map<*, *> -> value.entries.take(256).associate { it.key.toString().take(160) to normalizeTree(it.value, depth + 1) }
        value is Iterable<*> -> value.take(256).map { normalizeTree(it, depth + 1) }
        value is Number || value is Boolean || value == null -> value
        else -> value.toString().take(4096)
    }

    private fun findString(map: Map<String, Any?>, keys: Set<String>): String {
        fun walk(value: Any?, depth: Int): String? {
            if (depth > 8) return null
            if (value is Map<*, *>) {
                value.entries.forEach { (key, child) ->
                    if (normalize(key.toString()) in keys) return child?.toString()?.take(160)
                    walk(child, depth + 1)?.let { return it }
                }
            }
            if (value is Iterable<*>) value.forEach { walk(it, depth + 1)?.let { found -> return found } }
            return null
        }
        return walk(map, 0).orEmpty()
    }

    private fun normalizedPath(url: String): String = runCatching { URI(url.take(4096)).path.orEmpty().lowercase().take(512) }.getOrDefault("")
    private fun normalize(value: String): String = value.lowercase().replace(Regex("[^a-z0-9]"), "")
    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        val CONFIG_TOKENS = setOf("rtp", "paytable", "reel", "weight", "probability", "multiplier", "maxwin", "symboltable", "mathversion")
    }
}

data class AdaptiveRtpSignal(
    val state: String,
    val baselineSamples: Int,
    val stateSamples: Int,
    val zeroWinShift: Double,
    val cappedReturnShift: Double,
    val zScore: Double,
    val repeatedBreaches: Int
)

/** Conservative state-conditioned detector with no assumed 96% RTP reference. */
class AdaptiveRtpDetector(
    private val capacityPerState: Int = 512,
    private val minimumSamples: Int = 100
) {
    private data class Outcome(val zeroWin: Boolean, val cappedReturn: Double)
    private val samples = linkedMapOf<String, ArrayDeque<Outcome>>()
    private val breaches = linkedMapOf<String, Int>()

    @Synchronized
    fun observe(state: String, bet: Double, win: Double): AdaptiveRtpSignal? {
        if (bet <= 0.0 || !bet.isFinite() || !win.isFinite() || win < 0.0) return null
        val bucket = samples.getOrPut(state.take(80)) { ArrayDeque() }
        bucket.addLast(Outcome(win <= 0.0, (win / bet).coerceIn(0.0, 20.0)))
        while (bucket.size > capacityPerState) bucket.removeFirst()
        if (state == "baseline") return null
        val baseline = samples["baseline"] ?: return null
        if (baseline.size < minimumSamples || bucket.size < minimumSamples) return null

        val baselineZero = baseline.count { it.zeroWin }.toDouble() / baseline.size
        val stateZero = bucket.count { it.zeroWin }.toDouble() / bucket.size
        val pooled = (baseline.count { it.zeroWin } + bucket.count { it.zeroWin }).toDouble() / (baseline.size + bucket.size)
        val standardError = sqrt(max(1e-12, pooled * (1.0 - pooled) * (1.0 / baseline.size + 1.0 / bucket.size)))
        val z = abs(stateZero - baselineZero) / standardError
        val baseReturn = baseline.map { it.cappedReturn }.average()
        val stateReturn = bucket.map { it.cappedReturn }.average()
        val zeroShift = stateZero - baselineZero
        val returnShift = stateReturn - baseReturn
        val breach = z >= 4.0 && zeroShift >= 0.12 && returnShift <= -0.15
        val count = if (breach) (breaches[state] ?: 0) + 1 else 0
        breaches[state] = count
        if (!breach) return null
        return AdaptiveRtpSignal(state, baseline.size, bucket.size, zeroShift, returnShift, z, count)
    }

    @Synchronized fun sampleCounts(): Map<String, Int> = samples.mapValues { it.value.size }
    @Synchronized fun reset() { samples.clear(); breaches.clear() }
}
