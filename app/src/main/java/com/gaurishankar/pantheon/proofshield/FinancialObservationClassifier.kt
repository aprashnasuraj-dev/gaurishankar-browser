package com.gaurishankar.pantheon.proofshield

import com.gaurishankar.pantheon.ShieldEvent
import java.util.ArrayDeque

/**
 * Deterministic financial routing gate.
 *
 * It classifies observations before round/statistical analysis. Field names are only supporting
 * evidence; a real round still requires an explicit provider round ID plus finite wager and payout.
 */
enum class FinancialBucket {
    REAL_ROUND,
    BALANCE_ONLY,
    CONFIGURATION,
    PARTIAL_ROUND,
    OUTCOME_ONLY,
    UNKNOWN
}

data class FinancialClassification(
    val bucket: FinancialBucket,
    val reason: String,
    val observedFields: Set<String> = emptySet(),
    val missingFields: Set<String> = emptySet()
)

class LakshmiFinancialClassifier {
    fun classify(event: ShieldEvent, decoded: DecodedPayload? = null): FinancialClassification {
        val keys = decoded?.structured?.let(::collectNormalizedKeys).orEmpty()
        val observed = linkedSetOf<String>()
        val hasTypedBet = event.bet.isValidWager()
        val hasTypedWin = event.win.isValidPayout()
        val hasRoundId = event.roundId.isNotBlank()
        if (hasTypedBet) observed += "bet"
        if (hasTypedWin) observed += "win"
        if (hasRoundId) observed += "provider_round_id"
        if (keys.any { it in BALANCE_KEYS }) observed += "balance"
        if (keys.any { it in CONFIG_KEYS }) observed += "configuration"
        if (keys.any { it in BET_KEYS }) observed += "decoded_bet_candidate"
        if (keys.any { it in WIN_KEYS }) observed += "decoded_win_candidate"

        val explicitConfiguration = event.type in CONFIG_EVENT_TYPES || event.category.uppercase() in CONFIG_CATEGORIES
        if (explicitConfiguration) {
            return FinancialClassification(
                bucket = FinancialBucket.CONFIGURATION,
                reason = "explicit configuration event",
                observedFields = observed
            )
        }

        // A provider-identified, fully typed round is stronger evidence than incidental config keys
        // included in the same response (for example maxWin or feature flags).
        val eligibleFinancialType = event.type in COMPLETE_ROUND_EVENT_TYPES
        if (eligibleFinancialType && event.valid && hasRoundId && hasTypedBet && hasTypedWin) {
            return FinancialClassification(
                bucket = FinancialBucket.REAL_ROUND,
                reason = "explicit round ID, wager, and payout",
                observedFields = observed
            )
        }

        val structuralConfiguration = keys.any { key -> CONFIG_TOKENS.any(key::contains) }
        if (structuralConfiguration) {
            return FinancialClassification(
                bucket = FinancialBucket.CONFIGURATION,
                reason = "configuration structure observed without a complete typed round",
                observedFields = observed
            )
        }

        if (event.type == "echo_outcome") {
            return FinancialClassification(
                bucket = FinancialBucket.OUTCOME_ONLY,
                reason = "DOM-only categorical outcome has no financial contract",
                observedFields = observed,
                missingFields = setOf("provider_round_id", "bet", "win")
            )
        }

        val balanceOnly = event.type == "balance_update" && !hasTypedBet && !hasTypedWin
        if (balanceOnly) {
            return FinancialClassification(
                bucket = FinancialBucket.BALANCE_ONLY,
                reason = "balance update without wager and payout",
                observedFields = observed,
                missingFields = setOf("bet", "win")
            )
        }

        val roundSignal = event.type in ROUND_EVENT_TYPES || hasRoundId || hasTypedBet || hasTypedWin ||
            keys.any { it in ROUND_KEYS || it in BET_KEYS || it in WIN_KEYS }
        if (roundSignal) {
            val missing = linkedSetOf<String>()
            if (!hasRoundId) missing += "provider_round_id"
            if (!hasTypedBet) missing += "bet"
            if (!hasTypedWin) missing += "win"
            return FinancialClassification(
                bucket = FinancialBucket.PARTIAL_ROUND,
                reason = "round-like observation is financially incomplete",
                observedFields = observed,
                missingFields = missing
            )
        }

        return FinancialClassification(FinancialBucket.UNKNOWN, "no financial, balance, or configuration contract", observed)
    }

    fun classify(fact: RoundFact): FinancialClassification {
        val observed = buildSet {
            if (fact.roundId.isNotBlank()) add("provider_round_id")
            if (fact.bet.isValidWager()) add("bet")
            if (fact.win.isValidPayout()) add("win")
            if (fact.balanceBefore?.isFinite() == true) add("balance_before")
            if (fact.balanceAfter?.isFinite() == true) add("balance_after")
            if (fact.settlementId.isNotBlank()) add("settlement")
        }
        val missing = linkedSetOf<String>()
        if (fact.roundId.isBlank() || fact.roundId.startsWith("derived-")) missing += "provider_round_id"
        if (!fact.bet.isValidWager()) missing += "bet"
        if (!fact.win.isValidPayout()) missing += "win"
        return if (missing.isEmpty() && fact.confidence >= MIN_COMPLETE_CONFIDENCE) {
            FinancialClassification(FinancialBucket.REAL_ROUND, "assembled round satisfies financial contract", observed)
        } else {
            FinancialClassification(FinancialBucket.PARTIAL_ROUND, "assembled round failed financial contract", observed, missing)
        }
    }

    private fun collectNormalizedKeys(root: Any?): Set<String> {
        val keys = linkedSetOf<String>()
        val queue = ArrayDeque<Pair<Any?, Int>>()
        queue.add(root to 0)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < MAX_NODES && keys.size < MAX_KEYS) {
            val (value, depth) = queue.removeFirst()
            if (depth > MAX_DEPTH || value == null) continue
            when (value) {
                is Map<*, *> -> value.entries.take(MAX_CHILDREN).forEach { (key, child) ->
                    keys += normalize(key?.toString().orEmpty())
                    if (child is Map<*, *> || child is Iterable<*>) queue.add(child to depth + 1)
                }
                is Iterable<*> -> value.take(MAX_CHILDREN).forEach { child ->
                    if (child is Map<*, *> || child is Iterable<*>) queue.add(child to depth + 1)
                }
            }
        }
        return keys
    }

    private fun Double?.isValidWager(): Boolean = this != null && isFinite() && this > 0.0 && this <= MAX_MONEY
    private fun Double?.isValidPayout(): Boolean = this != null && isFinite() && this >= 0.0 && this <= MAX_MONEY
    private fun normalize(value: String): String = value.lowercase().replace(Regex("[^a-z0-9]"), "")

    private companion object {
        const val MAX_MONEY = 1.0e12
        const val MIN_COMPLETE_CONFIDENCE = 0.70
        const val MAX_NODES = 512
        const val MAX_KEYS = 256
        const val MAX_DEPTH = 8
        const val MAX_CHILDREN = 128

        val COMPLETE_ROUND_EVENT_TYPES = setOf("spin_observation", "round_fact")
        val ROUND_EVENT_TYPES = COMPLETE_ROUND_EVENT_TYPES + setOf("spin_partial", "round_settlement", "round_reveal", "round_commitment")
        val CONFIG_EVENT_TYPES = setOf("config_snapshot", "paytable", "manifest")
        val CONFIG_CATEGORIES = setOf("CONFIG", "PAYTABLE", "MANIFEST")
        val ROUND_KEYS = setOf("roundid", "gameid", "spinid", "transactionid", "settlementid")
        val BET_KEYS = setOf("bet", "betamount", "wager", "stake", "totalbet")
        val WIN_KEYS = setOf("win", "winamount", "payout", "prize", "creditedpayout")
        val BALANCE_KEYS = setOf("balance", "walletbalance", "balancebefore", "balanceafter", "cashbalance")
        val CONFIG_KEYS = setOf("paytable", "rtp", "reels", "reelset", "weights", "probability", "mathversion", "maxwin")
        val CONFIG_TOKENS = setOf("paytable", "mathversion", "reelset", "probability", "symboltable", "featureflag")
    }
}
