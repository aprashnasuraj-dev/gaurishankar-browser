package com.gaurishankar.pantheon.shield

import com.gaurishankar.pantheon.ShieldRing

enum class PantheonCore { INDRA, SURYA, CHANDRA, LAKSHMI, KRISHNA, PARVATI }
enum class PantheonHealth { LEARNING, ACTIVE, WARNING, CRITICAL }
enum class NotificationSeverity { INFO, CAUTION, CRITICAL }

data class ProviderIdentity(
    val tag: String = "local",
    val host: String = "",
    val family: String = "LOCAL",
    val confidence: Float = 0.50f,
    val journeyId: String = "anonymous"
)

data class IndraFinding(val identity: ProviderIdentity, val changed: Boolean, val quality: Float)

data class SuryaFinding(
    val schemaHash: String,
    val baseline: Boolean,
    val matched: Boolean,
    val captureLimited: Boolean,
    val path: String,
    val quality: Float
)

data class ChandraFinding(
    val sampleCount: Int,
    val durationMs: Long,
    val medianMs: Double,
    val madMs: Double,
    val anomaly: Boolean,
    val quality: Float
)

data class LakshmiFinding(
    val validRounds: Int,
    val observedRtpPercent: Double?,
    val bonusRatePercent: Double?,
    val currentLossStreak: Int,
    val burst5Of7: Boolean,
    val severeLoss: Boolean,
    val quality: Float
)

data class KrishnaFinding(
    val observations: Int,
    val symbolCount: Int,
    val adjacentSymbolSimilarity: Boolean,
    val frequencyDrift: Boolean,
    val quality: Float
)

data class NotificationEvent(
    val id: Long,
    val timestampMs: Long,
    val severity: NotificationSeverity,
    val title: String,
    val message: String
)

data class ShieldStateSnapshot(
    val ring: ShieldRing = ShieldRing.BEACON,
    val providerTag: String = "local",
    val providerFamily: String = "LOCAL",
    val confidenceScore: Float = 0.50f,
    val indra: PantheonHealth = PantheonHealth.LEARNING,
    val surya: PantheonHealth = PantheonHealth.LEARNING,
    val chandra: PantheonHealth = PantheonHealth.LEARNING,
    val lakshmi: PantheonHealth = PantheonHealth.LEARNING,
    val krishna: PantheonHealth = PantheonHealth.LEARNING,
    val schemaObservations: Int = 0,
    val schemaDrifts: Int = 0,
    val timingSamples: Int = 0,
    val timingAnomalies: Int = 0,
    val validRounds: Int = 0,
    val observedRtpPercent: Double? = null,
    val bonusRatePercent: Double? = null,
    val currentLossStreak: Int = 0,
    val outcomeBursts: Int = 0,
    val symbolObservations: Int = 0,
    val symbolAdjacencyObservations: Int = 0,
    val frequencyDrifts: Int = 0,
    val evidenceEvents: Int = 0,
    val epochId: String = "boot",
    val epochIndex: Long = 0L,
    val resetCount: Int = 0,
    val headline: String = "Pantheon learning",
    val detail: String = "Waiting for browser evidence"
)
