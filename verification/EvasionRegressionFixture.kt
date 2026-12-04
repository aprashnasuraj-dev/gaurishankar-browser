package com.gaurishankar.pantheon.proofshield.evasion

import com.gaurishankar.pantheon.ShieldEvent
import com.gaurishankar.pantheon.proofshield.CanonicalEvidence
import com.gaurishankar.pantheon.proofshield.CaptureLayer
import com.gaurishankar.pantheon.proofshield.CoverageState
import com.gaurishankar.pantheon.proofshield.EvidencePriority
import com.gaurishankar.pantheon.proofshield.PayloadKind

private fun canonical(sequence: Long, event: ShieldEvent) = CanonicalEvidence(
    sequence = sequence,
    sourceEventId = "event-$sequence",
    type = event.type,
    layer = CaptureLayer.PRIME,
    sessionId = "s",
    journeyId = "j",
    frameId = "top",
    documentId = "d",
    roundId = event.roundId,
    rulesVersion = "rules-1",
    requestId = "q$sequence",
    url = event.url,
    timestampMs = event.timestampMs,
    payloadKind = PayloadKind.JSON,
    payloadHash = "",
    capturedBytes = 0,
    originalBytes = 0,
    truncated = false,
    priority = EvidencePriority.CRITICAL,
    coverage = CoverageState.COMPLETE,
    analyzable = true,
    missingFields = emptySet(),
    websocket = null,
    attributes = emptyMap()
)

fun main() {
    check(isNearQuantizationBoundary(49.99)) { "49.99ms must round to 50ms quantization boundary" }
    check(isNearQuantizationBoundary(99.60)) { "99.60ms must round to 100ms quantization boundary" }
    check(!isNearQuantizationBoundary(48.99)) { "48.99ms must not be a quantization boundary" }

    val synthetic = SyntheticRtpDetector()
    var sequence = 0L
    var finding: FusionFinding? = null
    fun spin(ratio: Double) {
        sequence++
        val event = ShieldEvent(
            type = "spin_observation",
            roundId = "partial-$sequence",
            bet = 1.0,
            win = ratio,
            valid = true,
            timestampMs = sequence
        )
        finding = synthetic.observe(event, canonical(sequence, event)) ?: finding
    }
    fun block(oneCount: Int) {
        repeat(20 - oneCount) { spin(0.0) }
        repeat(oneCount) { spin(1.0) }
    }
    block(5); block(5); block(6); block(7)
    check(finding == null) { "full blocks unexpectedly produced a finding before partial-window corroboration: $finding" }
    repeat(14) { spin(0.0) }
    repeat(4) { spin(1.0) }
    spin(0.75)
    check(finding != null) { "19-spin partial block was discarded" }
    check("repeating_normalized_partial_payout_sum" in finding!!.corroboration) {
        "partial block did not participate in corroboration: ${finding!!.corroboration}"
    }

    val drift = SequentialDriftDetector(8, 4, 1.0, 0.10, 2)
    repeat(12) { drift.observe(1.0) }
    var driftSignal: DriftSignal? = null
    repeat(12) { driftSignal = drift.observe(2.0) ?: driftSignal }
    check(driftSignal != null) { "drift fixture did not establish a breach" }
    drift.reset()
    repeat(31) { index ->
        check(drift.observe(2.0) == null) { "drift state leaked across reset at sample $index" }
    }

    val estimatedBytes = EvasionFusionEngine().estimatedStateBytes()
    check(estimatedBytes < 2 * 1024 * 1024) { "EvasionFusion bounded state exceeds 2 MiB: $estimatedBytes" }

    println("EVASION_REGRESSION PASS rounding=true partial=${finding!!.corroboration.sorted()} reset=true estimatedStateBytes=$estimatedBytes")
}
