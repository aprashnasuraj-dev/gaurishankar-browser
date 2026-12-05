package com.gaurishankar.pantheon.shield

import com.gaurishankar.pantheon.EvidenceEpoch
import com.gaurishankar.pantheon.ShieldRing
import com.gaurishankar.pantheon.proofshield.ParvatiAdjudicator
import com.gaurishankar.pantheon.proofshield.ProofGrade
import com.gaurishankar.pantheon.proofshield.ShieldId
import com.gaurishankar.pantheon.proofshield.UserAction
import java.util.EnumMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Unified confidence and immutable HUD projection for the Pantheon. */
object Parvati {
    private val scores = EnumMap<PantheonCore, Float>(PantheonCore::class.java).apply {
        PantheonCore.entries.forEach { put(it, INITIAL_SCORE) }
    }
    private val atomic = AtomicReference(ShieldStateSnapshot())
    private val mutable = MutableStateFlow(atomic.get())
    val state: StateFlow<ShieldStateSnapshot> = mutable.asStateFlow()
    private val notifications = ConcurrentLinkedQueue<NotificationEvent>()
    private val sequence = AtomicLong(0L)
    private val adjudicator = ParvatiAdjudicator(128)
    private var resetRouter: ShieldResetRouter? = null
    private var armed = true

    @Synchronized fun bindResetRouter(router: ShieldResetRouter) { resetRouter = router }
    @Synchronized fun updateRing(ring: ShieldRing, message: String) = publish(atomic.get().copy(ring = ring, headline = "Shield: ${ring.name.lowercase().replaceFirstChar { it.uppercase() }}", detail = message.take(180)))
    @Synchronized fun updateEpoch(epoch: EvidenceEpoch) = publish(atomic.get().copy(epochId = epoch.id, epochIndex = epoch.index))

    @Synchronized fun onIndra(finding: IndraFinding) {
        scores[PantheonCore.INDRA] = blend(scores.getValue(PantheonCore.INDRA), finding.quality)
        publishWithConfidence(atomic.get().copy(
            providerTag = finding.identity.tag,
            providerFamily = finding.identity.family,
            indra = health(finding.quality),
            evidenceEvents = atomic.get().evidenceEvents + 1,
            detail = if (finding.changed) "Provider context changed to ${finding.identity.family}" else atomic.get().detail
        ))
    }

    @Synchronized fun onSurya(finding: SuryaFinding) {
        scores[PantheonCore.SURYA] = blend(scores.getValue(PantheonCore.SURYA), finding.quality)
        val drift = !finding.matched && !finding.baseline
        publishWithConfidence(atomic.get().copy(
            surya = health(finding.quality), schemaObservations = atomic.get().schemaObservations + 1,
            schemaDrifts = atomic.get().schemaDrifts + if (drift) 1 else 0,
            evidenceEvents = atomic.get().evidenceEvents + 1,
            headline = if (drift) "Schema change detected" else atomic.get().headline,
            detail = if (drift) "Surya observed structural drift at ${finding.path}" else atomic.get().detail
        ))
        if (drift) notify(NotificationSeverity.CRITICAL, "Surya structural drift", finding.path)
    }

    @Synchronized fun onChandra(finding: ChandraFinding) {
        scores[PantheonCore.CHANDRA] = blend(scores.getValue(PantheonCore.CHANDRA), finding.quality)
        publishWithConfidence(atomic.get().copy(
            chandra = health(finding.quality), timingSamples = atomic.get().timingSamples + 1,
            timingAnomalies = atomic.get().timingAnomalies + if (finding.anomaly) 1 else 0,
            evidenceEvents = atomic.get().evidenceEvents + 1,
            headline = if (finding.anomaly) "Timing anomaly" else atomic.get().headline,
            detail = if (finding.anomaly) "${finding.durationMs}ms vs median ${"%.0f".format(finding.medianMs)}ms" else atomic.get().detail
        ))
        if (finding.anomaly) notify(NotificationSeverity.CAUTION, "Chandra timing anomaly", "${finding.durationMs} ms response")
    }

    @Synchronized fun onLakshmi(finding: LakshmiFinding) {
        scores[PantheonCore.LAKSHMI] = blend(scores.getValue(PantheonCore.LAKSHMI), finding.quality)
        val warning = finding.burst5Of7 || finding.severeLoss
        publishWithConfidence(atomic.get().copy(
            lakshmi = health(finding.quality), validRounds = finding.validRounds,
            observedRtpPercent = finding.observedRtpPercent, bonusRatePercent = finding.bonusRatePercent,
            currentLossStreak = finding.currentLossStreak,
            outcomeBursts = atomic.get().outcomeBursts + if (finding.burst5Of7) 1 else 0,
            evidenceEvents = atomic.get().evidenceEvents + 1,
            headline = if (finding.severeLoss) "Session-Risk Warning" else if (warning) "Outcome burst" else atomic.get().headline,
            detail = if (warning) "Lakshmi observed a concentrated loss sequence" else atomic.get().detail
        ))
        if (warning) notify(if (finding.severeLoss) NotificationSeverity.CRITICAL else NotificationSeverity.CAUTION, "Lakshmi sequence finding", "Loss streak ${finding.currentLossStreak}")
    }

    @Synchronized fun onBonusTrigger(snapshot: BonusObservationSnapshot) {
        notify(
            NotificationSeverity.INFO,
            "Bonus observation",
            "#${snapshot.triggerCount} from ${snapshot.lastSource.ifBlank { "classified evidence" }}"
        )
    }

    @Synchronized fun onKrishna(finding: KrishnaFinding) {
        scores[PantheonCore.KRISHNA] = blend(scores.getValue(PantheonCore.KRISHNA), finding.quality)
        publishWithConfidence(atomic.get().copy(
            krishna = health(finding.quality), symbolObservations = finding.observations,
            symbolAdjacencyObservations = atomic.get().symbolAdjacencyObservations + if (finding.adjacentSymbolSimilarity) 1 else 0,
            frequencyDrifts = atomic.get().frequencyDrifts + if (finding.frequencyDrift) 1 else 0,
            evidenceEvents = atomic.get().evidenceEvents + 1,
            headline = if (finding.frequencyDrift) "Symbol frequency drift" else atomic.get().headline,
            detail = if (finding.adjacentSymbolSimilarity) "Krishna observed adjacent symbol similarity only; game geometry is unavailable, so near-miss analysis is unsupported" else atomic.get().detail
        ))
        if (finding.frequencyDrift) notify(NotificationSeverity.CAUTION, "Krishna frequency drift", "Symbol distribution moved away from baseline")
    }

    @Synchronized fun quality(core: PantheonCore, quality: Float, detail: String) {
        scores[core] = blend(scores.getValue(core), quality)
        publishWithConfidence(atomic.get().copy(detail = detail.take(180)))
    }


    @Synchronized fun resetForPage(epoch: EvidenceEpoch) {
        val current = atomic.get()
        scores[PantheonCore.CHANDRA] = INITIAL_SCORE
        scores[PantheonCore.LAKSHMI] = INITIAL_SCORE
        publish(current.copy(
            chandra = PantheonHealth.LEARNING,
            lakshmi = PantheonHealth.LEARNING,
            timingSamples = 0,
            timingAnomalies = 0,
            validRounds = 0,
            observedRtpPercent = null,
            bonusRatePercent = null,
            currentLossStreak = 0,
            detail = "New page; page-scoped financial and timing evidence reset",
            epochId = epoch.id,
            epochIndex = epoch.index
        ))
    }

    @Synchronized fun resetForJourney(epoch: EvidenceEpoch) {
        PantheonCore.entries.forEach { scores[it] = INITIAL_SCORE }
        armed = true
        val current = atomic.get()
        publish(current.copy(
            confidenceScore = INITIAL_SCORE, indra = PantheonHealth.LEARNING, surya = PantheonHealth.LEARNING,
            chandra = PantheonHealth.LEARNING, lakshmi = PantheonHealth.LEARNING, krishna = PantheonHealth.LEARNING,
            schemaObservations = 0, schemaDrifts = 0, timingSamples = 0, timingAnomalies = 0,
            validRounds = 0, observedRtpPercent = null, bonusRatePercent = null, currentLossStreak = 0,
            outcomeBursts = 0, symbolObservations = 0, symbolAdjacencyObservations = 0, frequencyDrifts = 0,
            evidenceEvents = 0, epochId = epoch.id, epochIndex = epoch.index,
            headline = "Pantheon learning", detail = "New journey baseline"
        ))
    }

    @Synchronized fun acknowledgeAnalysisReset(reason: String, epoch: EvidenceEpoch) {
        PantheonCore.entries.forEach { scores[it] = maxOf(scores.getValue(it), 0.52f) }
        armed = false
        publish(atomic.get().copy(
            confidenceScore = confidence(), resetCount = atomic.get().resetCount + 1,
            epochId = epoch.id, epochIndex = epoch.index,
            headline = "Analysis memory reset", detail = reason.take(180)
        ))
        notify(NotificationSeverity.CAUTION, "Parvati reset analysis", "Browser and network remained active")
    }

    fun pollNotification(): NotificationEvent? = notifications.poll()
    fun notificationCount(): Int = notifications.size

    @Synchronized private fun publishWithConfidence(next: ShieldStateSnapshot) {
        val score = confidence()
        publish(parvatiHeadline(score, next).copy(confidenceScore = score))
        if (armed && score < 0.30f) {
            armed = false
            resetRouter?.requestAnalysisReset("Pantheon confidence ${"%.2f".format(score)} below 0.30")
        } else if (!armed && score >= 0.50f) armed = true
    }

    private fun parvatiHeadline(score: Float, state: ShieldStateSnapshot): ShieldStateSnapshot = state.copy(
        headline = when {
            score < 0.30f -> "Low evidence confidence"
            state.schemaDrifts > 0 -> "Review structural findings"
            state.timingAnomalies > 0 || state.outcomeBursts > 0 -> "Review behavioral findings"
            score >= 0.80f && state.evidenceEvents >= 10 -> "Pantheon evidence stable"
            else -> state.headline
        }
    )

    private fun notify(severity: NotificationSeverity, title: String, message: String) {
        val now = System.currentTimeMillis()
        val action = adjudicator.adjudicate(
            UserAction(
                id = "notification-${sequence.get() + 1}",
                title = title.take(80),
                explanation = message.take(180),
                nextAction = when (severity) {
                    NotificationSeverity.INFO -> "Continue observing"
                    NotificationSeverity.CAUTION -> "Pause and review the evidence"
                    NotificationSeverity.CRITICAL -> "Stop the session and export evidence"
                },
                grade = when (severity) {
                    NotificationSeverity.INFO -> ProofGrade.P1_OBSERVATION
                    NotificationSeverity.CAUTION -> ProofGrade.P2_INCOMPATIBILITY
                    NotificationSeverity.CRITICAL -> ProofGrade.P2_INCOMPATIBILITY
                },
                shield = ShieldId.PARVATI,
                fingerprint = "${severity.name}|${title.take(80)}|${message.take(120)}"
            ),
            now
        ) ?: return
        while (notifications.size >= MAX_NOTIFICATIONS) notifications.poll()
        notifications.offer(NotificationEvent(sequence.incrementAndGet(), now, severity, action.title, "${action.explanation} · ${action.nextAction}"))
    }
    private fun blend(previous: Float, sample: Float): Float = (previous * 0.65f + sample.coerceIn(0f, 1f) * 0.35f).coerceIn(0f, 1f)
    private fun confidence(): Float {
        val weighted = scores.getValue(PantheonCore.INDRA) * 0.12f + scores.getValue(PantheonCore.SURYA) * 0.22f +
            scores.getValue(PantheonCore.CHANDRA) * 0.18f + scores.getValue(PantheonCore.LAKSHMI) * 0.24f +
            scores.getValue(PantheonCore.KRISHNA) * 0.24f
        val weakest = listOf(PantheonCore.SURYA, PantheonCore.CHANDRA, PantheonCore.LAKSHMI, PantheonCore.KRISHNA).minOf { scores.getValue(it) }
        return (weighted * 0.65f + weakest * 0.35f).coerceIn(0f, 1f)
    }
    private fun health(quality: Float): PantheonHealth = when {
        quality < 0.15f -> PantheonHealth.CRITICAL
        quality < 0.55f -> PantheonHealth.WARNING
        quality < 0.80f -> PantheonHealth.LEARNING
        else -> PantheonHealth.ACTIVE
    }
    private fun publish(value: ShieldStateSnapshot) { atomic.set(value); mutable.value = value }

    private const val INITIAL_SCORE = 0.55f
    private const val MAX_NOTIFICATIONS = 10
}
