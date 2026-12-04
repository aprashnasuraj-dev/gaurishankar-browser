package com.gaurishankar.pantheon.proofshield

import com.gaurishankar.pantheon.ShieldEvent
import java.security.MessageDigest
import java.util.LinkedHashMap
import kotlin.math.abs

/**
 * URL-agnostic round reconstruction from typed events and decoded payloads.
 * It refuses to invent wagers or payouts: complete rounds require explicit financial fields.
 */
data class RoundFact(
    val sourceId: String,
    val journeyId: String,
    val providerId: String,
    val gameId: String,
    val gameVersion: String,
    val rulesVersion: String,
    val roundId: String,
    val timestampMs: Long,
    val bet: Double,
    val win: Double,
    val balanceBefore: Double?,
    val balanceAfter: Double?,
    val mode: String,
    val reelSet: String,
    val symbols: List<String>,
    val commitment: String,
    val reveal: String,
    val settlementId: String,
    val confidence: Double,
    val provenance: Set<String>
)

data class RoundAssemblyResult(
    val complete: RoundFact?,
    val partial: Boolean,
    val roundId: String,
    val observedFields: Set<String>,
    val missingFields: Set<String>,
    val confidence: Double
)

class GenericRoundAssembler(
    private val maxOpenRounds: Int = 128,
    private val maxCompletedDedupe: Int = 512
) {
    private val open = object : LinkedHashMap<String, MutableRound>(maxOpenRounds, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MutableRound>?): Boolean = size > maxOpenRounds
    }
    private val completed = object : LinkedHashMap<String, Unit>(maxCompletedDedupe, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?): Boolean = size > maxCompletedDedupe
    }

    @Synchronized
    fun observe(
        event: ShieldEvent,
        decoded: DecodedPayload,
        journeyId: String,
        providerId: String
    ): RoundAssemblyResult? {
        val values = flatten(decoded.structured)
        val explicitRoundId = event.roundId.ifBlank { firstString(values, ROUND_KEYS) }
        val financialSignal = event.bet != null || event.win != null || values.keys.any { normalize(it) in BET_KEYS || normalize(it) in WIN_KEYS }
        val roundSignal = event.type in ROUND_EVENT_TYPES || financialSignal || explicitRoundId.isNotBlank()
        if (!roundSignal) return null

        val fallbackKey = listOf(journeyId, providerId, event.requestId, event.documentId, event.timestampMs / 10_000L).joinToString("|")
        val roundId = explicitRoundId.take(160).ifBlank { "derived-${sha256(fallbackKey).take(20)}" }
        val key = "$journeyId|$roundId"
        val state = open.getOrPut(key) { MutableRound(roundId = roundId, firstSeenAtMs = event.timestampMs) }
        state.lastSeenAtMs = maxOf(state.lastSeenAtMs, event.timestampMs)
        state.provenance += event.type
        state.provenance += decoded.decoderPath
        state.captureConfidence = minOf(state.captureConfidence, decoded.confidence)
        state.providerId = providerId.ifBlank { state.providerId }
        state.journeyId = journeyId.ifBlank { state.journeyId }
        state.gameId = eventValue(event, values, GAME_KEYS, state.gameId)
        state.gameVersion = eventValue(event, values, GAME_VERSION_KEYS, state.gameVersion)
        state.rulesVersion = event.rulesVersion.ifBlank { firstString(values, RULES_KEYS).ifBlank { state.rulesVersion } }
        state.mode = firstString(values, MODE_KEYS).ifBlank { state.mode }
        state.reelSet = firstString(values, REEL_SET_KEYS).ifBlank { state.reelSet }
        state.commitment = firstString(values, COMMITMENT_KEYS).ifBlank { state.commitment }
        state.reveal = firstString(values, REVEAL_KEYS).ifBlank { state.reveal }
        state.settlementId = firstString(values, SETTLEMENT_KEYS).ifBlank { state.settlementId }
        state.symbols = (state.symbols + extractSymbols(values)).distinct().take(256)

        event.bet?.takeIf(::validMoney)?.let { state.bet = it; state.betSource = "typed_event" }
        event.win?.takeIf(::validMoney)?.let { state.win = it; state.winSource = "typed_event" }
        firstNumber(values, BET_KEYS)?.takeIf(::validMoney)?.let { if (state.bet == null) { state.bet = it; state.betSource = "decoded_exact_key" } }
        firstNumber(values, WIN_KEYS)?.takeIf(::validMoney)?.let { if (state.win == null) { state.win = it; state.winSource = "decoded_exact_key" } }

        val balances = numbers(values, BALANCE_KEYS)
        if (balances.isNotEmpty()) {
            if (state.balanceBefore == null) state.balanceBefore = balances.first()
            state.balanceAfter = balances.last()
        }
        firstNumber(values, BALANCE_BEFORE_KEYS)?.let { state.balanceBefore = it }
        firstNumber(values, BALANCE_AFTER_KEYS)?.let { state.balanceAfter = it }

        val observed = buildSet {
            if (state.bet != null) add("bet")
            if (state.win != null) add("win")
            if (explicitRoundId.isNotBlank()) add("provider_round_id") else add("derived_round_id")
            if (state.balanceBefore != null) add("balance_before")
            if (state.balanceAfter != null) add("balance_after")
            if (state.symbols.isNotEmpty()) add("symbols")
            if (state.commitment.isNotBlank()) add("commitment")
            if (state.reveal.isNotBlank()) add("reveal")
            if (state.settlementId.isNotBlank()) add("settlement")
        }
        val missing = buildSet {
            if (state.bet == null) add("bet")
            if (state.win == null) add("win")
            if (explicitRoundId.isBlank()) add("provider_round_id")
        }
        val confidence = confidence(state, explicitRoundId.isNotBlank(), decoded)
        val complete = state.bet != null && state.win != null && explicitRoundId.isNotBlank() && confidence >= 0.70
        if (!complete) {
            val signature = observed.sorted().joinToString("|") + "::" + missing.sorted().joinToString("|")
            if (signature == state.lastPartialSignature) return null
            state.lastPartialSignature = signature
            return RoundAssemblyResult(null, true, roundId, observed, missing, confidence)
        }

        val fact = RoundFact(
            sourceId = sha256("$key|${state.bet}|${state.win}|${state.lastSeenAtMs}|${state.settlementId}"),
            journeyId = journeyId,
            providerId = providerId,
            gameId = state.gameId,
            gameVersion = state.gameVersion,
            rulesVersion = state.rulesVersion,
            roundId = roundId,
            timestampMs = state.lastSeenAtMs,
            bet = state.bet!!,
            win = state.win!!,
            balanceBefore = state.balanceBefore,
            balanceAfter = state.balanceAfter,
            mode = state.mode,
            reelSet = state.reelSet,
            symbols = state.symbols,
            commitment = state.commitment,
            reveal = state.reveal,
            settlementId = state.settlementId,
            confidence = confidence,
            provenance = state.provenance.toSet()
        )
        if (fact.sourceId in completed) return null
        completed[fact.sourceId] = Unit
        open.remove(key)
        return RoundAssemblyResult(fact, false, roundId, observed, emptySet(), confidence)
    }

    @Synchronized fun reset() { open.clear(); completed.clear() }
    @Synchronized fun openRoundCount(): Int = open.size

    private fun confidence(state: MutableRound, providerRoundId: Boolean, decoded: DecodedPayload): Double {
        var score = 0.0
        if (providerRoundId) score += 0.25
        if (state.betSource == "typed_event") score += 0.25 else if (state.betSource.isNotBlank()) score += 0.18
        if (state.winSource == "typed_event") score += 0.25 else if (state.winSource.isNotBlank()) score += 0.18
        if (state.settlementId.isNotBlank()) score += 0.08
        if (state.balanceBefore != null && state.balanceAfter != null) score += 0.08
        if (decoded.truncated || decoded.opaque) score -= 0.20
        return (score * decoded.confidence.coerceIn(0.2, 1.0)).coerceIn(0.0, 1.0)
    }

    private fun flatten(root: Any?): Map<String, List<Any?>> {
        val out = linkedMapOf<String, MutableList<Any?>>()
        fun walk(path: String, value: Any?, depth: Int) {
            if (depth > 10 || out.size > 4096) return
            when (value) {
                is Map<*, *> -> value.entries.take(512).forEach { (key, child) ->
                    val childPath = if (path.isBlank()) key.toString() else "$path.${key}"
                    walk(childPath, child, depth + 1)
                }
                is Iterable<*> -> value.take(512).forEachIndexed { index, child -> walk("$path[$index]", child, depth + 1) }
                else -> out.getOrPut(path) { mutableListOf() }.add(value)
            }
        }
        walk("", root, 0)
        return out
    }

    private fun firstString(values: Map<String, List<Any?>>, keys: Set<String>): String =
        matching(values, keys).asSequence().mapNotNull { it?.toString()?.trim() }.firstOrNull { it.isNotBlank() }.orEmpty().take(160)

    private fun firstNumber(values: Map<String, List<Any?>>, keys: Set<String>): Double? =
        matching(values, keys).asSequence().mapNotNull(::toNumber).firstOrNull()

    private fun numbers(values: Map<String, List<Any?>>, keys: Set<String>): List<Double> = matching(values, keys).mapNotNull(::toNumber)

    private fun matching(values: Map<String, List<Any?>>, keys: Set<String>): List<Any?> = values.entries
        .filter { normalize(it.key.substringAfterLast('.').substringBefore('[')) in keys }
        .flatMap { it.value }

    private fun extractSymbols(values: Map<String, List<Any?>>): List<String> = values.entries
        .filter { normalize(it.key.substringAfterLast('.').substringBefore('[')) in SYMBOL_KEYS }
        .flatMap { it.value }
        .flatMap { value -> when (value) {
            is Iterable<*> -> value.mapNotNull { it?.toString() }
            else -> listOfNotNull(value?.toString())
        } }
        .map { it.trim().take(80) }
        .filter { it.isNotBlank() }
        .take(256)

    private fun eventValue(event: ShieldEvent, values: Map<String, List<Any?>>, keys: Set<String>, prior: String): String =
        firstString(values, keys).ifBlank { prior }

    private fun toNumber(value: Any?): Double? = when (value) {
        is Number -> value.toDouble().takeIf(Double::isFinite)
        is String -> value.trim().replace(",", "").removePrefix("$").toDoubleOrNull()?.takeIf(Double::isFinite)
        else -> null
    }

    private fun validMoney(value: Double): Boolean = value.isFinite() && value >= 0.0 && value <= 1.0e12
    private fun normalize(value: String): String = value.lowercase().replace(Regex("[^a-z0-9]"), "")
    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private data class MutableRound(
        val roundId: String,
        val firstSeenAtMs: Long,
        var lastSeenAtMs: Long = firstSeenAtMs,
        var journeyId: String = "",
        var providerId: String = "",
        var gameId: String = "",
        var gameVersion: String = "",
        var rulesVersion: String = "",
        var bet: Double? = null,
        var win: Double? = null,
        var betSource: String = "",
        var winSource: String = "",
        var balanceBefore: Double? = null,
        var balanceAfter: Double? = null,
        var mode: String = "base",
        var reelSet: String = "unknown",
        var symbols: List<String> = emptyList(),
        var commitment: String = "",
        var reveal: String = "",
        var settlementId: String = "",
        var captureConfidence: Double = 1.0,
        var lastPartialSignature: String = "",
        val provenance: MutableSet<String> = linkedSetOf()
    )

    private companion object {
        val ROUND_EVENT_TYPES = setOf("spin_observation", "spin_partial", "round_commitment", "round_reveal", "round_settlement", "balance_update", "round_fact")
        val ROUND_KEYS = setOf("roundid", "gameroundid", "spinid", "transactionid", "gamecycleid", "playid")
        val BET_KEYS = setOf("bet", "betamount", "totalbet", "wager", "wageramount", "stake", "stakeamount")
        val WIN_KEYS = setOf("win", "winamount", "totalwin", "payout", "payoutamount", "prize", "award")
        val BALANCE_KEYS = setOf("balance", "cashbalance", "walletbalance", "accountbalance")
        val BALANCE_BEFORE_KEYS = setOf("balancebefore", "previousbalance", "openingbalance")
        val BALANCE_AFTER_KEYS = setOf("balanceafter", "newbalance", "closingbalance")
        val GAME_KEYS = setOf("gameid", "gamecode", "slug", "game")
        val GAME_VERSION_KEYS = setOf("gameversion", "buildversion", "clientversion")
        val RULES_KEYS = setOf("rulesversion", "paytableversion", "mathversion", "reelversion")
        val MODE_KEYS = setOf("mode", "gamemode", "featuremode", "bonusmode")
        val REEL_SET_KEYS = setOf("reelset", "reelsetid", "mathmodel", "parsheet")
        val SYMBOL_KEYS = setOf("symbols", "reels", "stops", "matrix", "grid", "resultgrid")
        val COMMITMENT_KEYS = setOf("commitment", "servercommitment", "commitmenthash", "seedhash")
        val REVEAL_KEYS = setOf("reveal", "serverseed", "seed", "nonce")
        val SETTLEMENT_KEYS = setOf("settlementid", "settlement", "transactionid", "ledgerid")
    }
}
