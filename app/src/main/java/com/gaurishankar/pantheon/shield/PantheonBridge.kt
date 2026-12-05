package com.gaurishankar.pantheon.shield

import com.gaurishankar.pantheon.EvidenceEpochManager
import com.gaurishankar.pantheon.RotatingShieldLog
import com.gaurishankar.pantheon.ShieldEvent
import com.gaurishankar.pantheon.ShieldRing
import com.gaurishankar.pantheon.ShieldRouter
import com.gaurishankar.pantheon.proofshield.ShieldCircuitRegistry
import com.gaurishankar.pantheon.proofshield.ShieldCircuitState
import com.gaurishankar.pantheon.proofshield.RoundFact
import com.gaurishankar.pantheon.proofshield.ShieldId

/** Deep integration point from Prime/Echo events to independently isolated Pantheon modules. */
class PantheonBridge(
    private val log: RotatingShieldLog,
    private val epochs: EvidenceEpochManager,
    private val circuits: ShieldCircuitRegistry = ShieldCircuitRegistry()
) {
    private val indra = Indra()
    private val surya = Surya()
    private val chandra = Chandra()
    private val lakshmi = Lakshmi(log::recordSystem)
    private val krishna = Krishna()
    private var journeyId = "anonymous"

    suspend fun observe(event: ShieldEvent, activeJourneyId: String, ring: ShieldRing) {
        guard(ShieldId.PARVATI) { Parvati.updateEpoch(epochs.current()) }
        if (activeJourneyId != journeyId) resetForJourney(activeJourneyId)

        val provider = if (event.url.isNotBlank()) guard(ShieldId.INDRA) {
            indra.observe(event.url, activeJourneyId)
        } else null
        provider?.let { guard(ShieldId.PARVATI) { Parvati.onIndra(it) } }
        val providerTag = provider?.identity?.tag ?: guard(ShieldId.INDRA) { indra.current().tag } ?: "unknown"

        when (event.type) {
            "navigation" -> provider?.let { if (it.changed) log.recordSystem("INDRA provider=${it.identity.tag}") }
            "probe_ready", "echo_ready" -> guard(ShieldId.PARVATI) {
                Parvati.quality(PantheonCore.INDRA, 0.96f, "Browser observation bridge ready")
            }
            "probe_error", "echo_failure" -> guard(ShieldId.PARVATI) {
                Parvati.quality(PantheonCore.INDRA, 0.35f, event.reason.ifBlank { "Observation bridge warning" })
            }
            "web_request_complete", "web_request_error", "echo_latency" -> if (event.durationMs >= 0) {
                guard(ShieldId.CHANDRA) { chandra.observe(providerTag, event.category.ifBlank { event.type }, event.durationMs) }?.let { finding ->
                    guard(ShieldId.PARVATI) { Parvati.onChandra(finding) }
                    if (finding.anomaly) log.recordSystem("CHANDRA ${finding.durationMs}ms median=${finding.medianMs} MAD=${finding.madMs}")
                }
            }
            "http_response", "echo_response" -> {
                guardSuspend(ShieldId.SURYA) {
                    surya.observe(providerTag, event.url, event.body, event.captureLimited || event.captureUnavailable)
                }?.let { finding ->
                    finding?.let {
                        guard(ShieldId.PARVATI) { Parvati.onSurya(it) }
                        if (!it.matched && !it.baseline) log.recordSystem("SURYA schema drift path=${it.path} hash=${it.schemaHash.take(12)}")
                    }
                }
                guard(ShieldId.KRISHNA) { krishna.observe(event.body) }?.let { finding ->
                    finding?.let {
                        guard(ShieldId.PARVATI) { Parvati.onKrishna(it) }
                        if (it.frequencyDrift) log.recordSystem("KRISHNA symbol frequency drift observations=${it.observations}")
                    }
                }
                if (event.durationMs >= 0) {
                    guard(ShieldId.CHANDRA) { chandra.observe(providerTag, "response", event.durationMs) }
                        ?.let { guard(ShieldId.PARVATI) { Parvati.onChandra(it) } }
                }
            }
            "echo_outcome" -> {
                val bonus = bonusHint(event)
                val transition = BonusObservationHub.observeOutcome(
                    bonus = bonus,
                    source = "echo_outcome",
                    timestampMs = event.timestampMs,
                    detail = event.reason.ifBlank { if (bonus) "Bonus-classified outcome" else "Non-bonus outcome" }
                )
                if (transition == BonusObservationTransition.TRIGGERED) {
                    guard(ShieldId.PARVATI) { Parvati.onBonusTrigger(BonusObservationHub.snapshot()) }
                }
                guard(ShieldId.LAKSHMI) {
                    val explicitOutcome = when (event.outcomeClass.uppercase()) {
                        "WIN" -> true
                        "LOSS" -> false
                        else -> null
                    }
                    lakshmi.observe(null, null, explicitOutcome, bonus)
                }?.let { it?.let { finding -> guard(ShieldId.PARVATI) { Parvati.onLakshmi(finding) } } }
            }
            "echo_redirect_burst" -> guard(ShieldId.PARVATI) {
                Parvati.quality(PantheonCore.INDRA, 0.42f, "Redirect burst: ${event.reason}")
            }
            "fingerprint_read", "echo_fingerprint" -> guard(ShieldId.PARVATI) {
                Parvati.quality(PantheonCore.INDRA, 0.94f, "Fingerprint read observed")
            }
        }
    }


    /** Accepts only a classifier-approved, complete financial round. */
    fun observeFinancialRound(fact: RoundFact) {
        val bonus = fact.mode.contains("bonus", ignoreCase = true) ||
            fact.mode.contains("free", ignoreCase = true) ||
            fact.provenance.any { value ->
                value.contains("bonus", ignoreCase = true) || value.contains("free_spin", ignoreCase = true)
            }
        val transition = BonusObservationHub.observeOutcome(
            bonus = bonus,
            source = "financial_round",
            timestampMs = System.currentTimeMillis(),
            detail = if (bonus) "Bonus-classified complete round" else "Non-bonus complete round"
        )
        if (transition == BonusObservationTransition.TRIGGERED) {
            guard(ShieldId.PARVATI) { Parvati.onBonusTrigger(BonusObservationHub.snapshot()) }
        }
        guard(ShieldId.LAKSHMI) {
            lakshmi.observe(fact.bet, fact.win, null, bonus)
        }?.let { finding ->
            finding?.let { guard(ShieldId.PARVATI) { Parvati.onLakshmi(it) } }
        }
    }

    fun updateRing(ring: ShieldRing, message: String) = guard(ShieldId.PARVATI) { Parvati.updateRing(ring, message) }
    fun bindRouter(router: ShieldRouter, resetAction: (String) -> Unit) = guard(ShieldId.PARVATI) {
        Parvati.bindResetRouter(ShieldResetRouter(router, resetAction))
    }


    fun resetForPage() {
        BonusObservationHub.resetPage()
        guard(ShieldId.CHANDRA) { chandra.reset() }
        guard(ShieldId.LAKSHMI) { lakshmi.reset() }
        listOf(ShieldId.CHANDRA, ShieldId.LAKSHMI).forEach(circuits::reset)
        guard(ShieldId.PARVATI) { Parvati.resetForPage(epochs.current()) }
    }

    fun resetForJourney(newJourneyId: String) {
        journeyId = newJourneyId
        BonusObservationHub.resetJourney()
        guard(ShieldId.INDRA) { indra.reset() }
        guard(ShieldId.SURYA) { surya.reset() }
        guard(ShieldId.CHANDRA) { chandra.reset() }
        guard(ShieldId.LAKSHMI) { lakshmi.reset() }
        guard(ShieldId.KRISHNA) { krishna.reset() }
        circuits.resetAll()
        guard(ShieldId.PARVATI) { Parvati.resetForJourney(epochs.current()) }
    }

    fun acknowledgeAnalysisReset(reason: String) {
        guard(ShieldId.SURYA) { surya.reset() }
        guard(ShieldId.CHANDRA) { chandra.reset() }
        guard(ShieldId.LAKSHMI) { lakshmi.reset() }
        guard(ShieldId.KRISHNA) { krishna.reset() }
        listOf(ShieldId.SURYA, ShieldId.CHANDRA, ShieldId.LAKSHMI, ShieldId.KRISHNA).forEach(circuits::reset)
        guard(ShieldId.PARVATI) { Parvati.acknowledgeAnalysisReset(reason, epochs.current()) }
    }

    fun circuitSnapshot(): List<ShieldCircuitState> = circuits.snapshot()

    private fun <T> guard(shield: ShieldId, block: () -> T): T? = circuits.execute(
        shield = shield,
        onFailure = { id, error, bypassed ->
            log.recordSystem("${id.name} failure ${error.javaClass.simpleName}: ${error.message.orEmpty().take(120)}" + if (bypassed) "; circuit bypassed" else "")
        },
        block = block
    )


    private suspend fun <T> guardSuspend(shield: ShieldId, block: suspend () -> T): T? = circuits.executeSuspend(
        shield = shield,
        onFailure = { id, error, bypassed ->
            log.recordSystem("${id.name} failure ${error.javaClass.simpleName}: ${error.message.orEmpty().take(120)}" + if (bypassed) "; circuit bypassed" else "")
        },
        block = block
    )

    private fun bonusHint(event: ShieldEvent): Boolean {
        val text = "${event.reason}|${event.body.orEmpty()}".take(4096).lowercase()
        return listOf("bonus", "free_spin", "freespin", "scatter", "feature").any(text::contains)
    }
}
