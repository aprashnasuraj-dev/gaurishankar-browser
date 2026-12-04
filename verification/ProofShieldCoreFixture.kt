import com.gaurishankar.pantheon.proofshield.*

private fun check(value: Boolean, message: String) { if (!value) error(message) }

fun main() {
    val bus = EvidenceBus(criticalCapacity = 2, normalCapacity = 2, telemetryCapacity = 2)
    val accepted = mutableListOf<CanonicalEvidence>()
    bus.subscribe { accepted += it }

    val first = RawEvidence(
        sourceEventId = "evt-1",
        type = "round_settlement",
        layer = CaptureLayer.PRIME,
        url = "https://operator.example/api/settle",
        requestId = "req-1",
        suppliedSessionId = "session-a",
        suppliedJourneyId = "journey-a",
        suppliedRoundId = "round-1",
        suppliedRulesVersion = "rules-7",
        timestampMs = 1000L,
        payload = ByteArray(20_000) { 7 },
        payloadKind = PayloadKind.JSON,
        recognizedEndpoint = true,
        priority = EvidencePriority.CRITICAL
    )
    val e1 = bus.publish(first)
    check(e1 != null, "first evidence rejected")
    check(e1!!.capturedBytes == 16 * 1024, "recognized endpoint was not capped at 16 KiB")
    check(e1.truncated, "large payload must be marked truncated")
    check(e1.coverage == CoverageState.PARTIAL, "truncated payload must be partial")
    check(e1.analyzable, "round with IDs should remain analyzable")

    check(bus.publish(first) == null, "duplicate source event accepted")
    check(accepted.size == 1, "one browser event produced more than one canonical record")

    val missingRound = bus.publish(first.copy(sourceEventId = "evt-2", suppliedRoundId = ""))
    check(missingRound != null, "missing-round evidence should be retained")
    check(!missingRound!!.analyzable, "missing round ID must block round analysis")
    check("roundId" in missingRound.missingFields, "coverage did not report missing round ID")

    val rejected = bus.publish(first.copy(sourceEventId = "evt-3", suppliedRoundId = "round-3"))
    check(rejected == null, "full critical queue must reject instead of silently dropping")
    val snap = bus.snapshot()
    check(snap.losses.duplicateEvents == 1L, "duplicate counter mismatch")
    check(snap.losses.criticalRejected == 1L, "critical rejection counter mismatch")

    val websocket = bus.publish(RawEvidence(
        sourceEventId = "ws-1",
        type = "websocket_frame",
        layer = CaptureLayer.PRIME,
        url = "wss://operator.example/socket",
        timestampMs = 2000L,
        payload = byteArrayOf(1,2,3,4),
        payloadKind = PayloadKind.WEBSOCKET_BINARY,
        priority = EvidencePriority.NORMAL,
        websocket = WebSocketMetadata(WebSocketDirection.SERVER_TO_CLIENT, opcode = 2, payloadLength = 4)
    ))
    check(websocket != null && websocket.websocket?.payloadHash == websocket.payloadHash, "WebSocket metadata hash not bound")

    val parvati = ParvatiAdjudicator()
    val action = UserAction("a", "Timing anomaly", "Persistent delay", "Pause and review", ProofGrade.P2_INCOMPATIBILITY, ShieldId.CHANDRA, "timing|p|spin")
    check(parvati.adjudicate(action, 10_000L) != null, "first warning suppressed")
    check(parvati.adjudicate(action, 20_000L) == null, "duplicate warning not suppressed")
    check(parvati.adjudicate(action, 50_001L) != null, "warning did not re-arm after cooldown")

    println("PROOFSHIELD_CORE_FIXTURE PASS accepted=${snap.accepted} duplicate=${snap.losses.duplicateEvents} criticalRejected=${snap.losses.criticalRejected}")
}
