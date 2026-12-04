import com.gaurishankar.pantheon.proofshield.*

private fun check(value: Boolean, message: String) { if (!value) error(message) }

private object FixtureAdapter : ProviderAdapter {
    override val adapterId = "fixture"
    override val version = 1
    override fun supports(url: String, type: String): Boolean = "fixture.test" in url
    override fun extractRoundId(raw: RawEvidence): String? = raw.attributes["adapterRound"]
    override fun extractRulesVersion(raw: RawEvidence): String? = raw.attributes["adapterRules"]
}

fun main() {
    val bus = EvidenceBus(criticalCapacity = 2, normalCapacity = 2, telemetryCapacity = 2)
    val jsonPayload = ByteArray(20_000) { index -> (index % 251).toByte() }
    val adapted = bus.publish(
        RawEvidence(
            sourceEventId = "adapter-1",
            type = "round_settlement",
            layer = CaptureLayer.PRIME,
            url = "https://fixture.test/api/settlement",
            requestId = "req-adapter",
            suppliedSessionId = "session-fixed",
            suppliedJourneyId = "journey-fixed",
            suppliedFrameId = "frame-fixed",
            suppliedDocumentId = "document-fixed",
            timestampMs = 100,
            payload = jsonPayload,
            payloadKind = PayloadKind.JSON,
            recognizedEndpoint = true,
            priority = EvidencePriority.CRITICAL,
            attributes = mapOf("adapterRound" to "round-adapter", "adapterRules" to "rules-adapter")
        ),
        listOf(FixtureAdapter)
    )
    check(adapted != null, "adapter evidence rejected")
    check(adapted!!.roundId == "round-adapter", "adapter round mapping failed")
    check(adapted.rulesVersion == "rules-adapter", "adapter rules mapping failed")
    check(adapted.sessionId == "session-fixed" && adapted.journeyId == "journey-fixed", "stable supplied IDs lost")
    check(adapted.frameId == "frame-fixed" && adapted.documentId == "document-fixed", "frame/document IDs lost")
    check(adapted.capturedBytes == 16 * 1024 && adapted.coverage == CoverageState.PARTIAL, "recognized 16 KiB capture failed")
    check(adapted.analyzable, "complete round mapping should be analyzable")

    val fallbackA = bus.publish(RawEvidence(
        sourceEventId = "fallback-a", type = "http_response", layer = CaptureLayer.PRIME,
        url = "https://other.example/api", requestId = "same-request", timestampMs = 200,
        payload = ByteArray(5000), payloadKind = PayloadKind.JSON, priority = EvidencePriority.NORMAL
    ))!!
    val fallbackB = bus.publish(RawEvidence(
        sourceEventId = "fallback-b", type = "http_response", layer = CaptureLayer.PRIME,
        url = "https://other.example/api", requestId = "same-request", timestampMs = 201,
        payload = ByteArray(10), payloadKind = PayloadKind.JSON, priority = EvidencePriority.NORMAL
    ))!!
    check(fallbackA.sessionId == fallbackB.sessionId, "fallback session ID is not stable")
    check(fallbackA.journeyId == fallbackB.journeyId, "fallback journey ID is not stable")
    check(fallbackA.capturedBytes == 4096 && fallbackA.coverage == CoverageState.PARTIAL, "default 4 KiB capture failed")

    val ws = bus.publish(RawEvidence(
        sourceEventId = "ws-binary", type = "websocket_frame", layer = CaptureLayer.PRIME,
        url = "wss://other.example/socket", timestampMs = 300,
        payload = byteArrayOf(1,2,3,4,5), payloadKind = PayloadKind.WEBSOCKET_BINARY,
        priority = EvidencePriority.TELEMETRY,
        websocket = WebSocketMetadata(WebSocketDirection.SERVER_TO_CLIENT, opcode = 2, payloadLength = 5)
    ))!!
    check(ws.websocket?.payloadLength == 5 && ws.websocket?.opcode == 2, "WebSocket metadata lost")
    check(ws.websocket?.payloadHash == ws.payloadHash && ws.payloadHash.length == 64, "WebSocket hash binding failed")

    val missing = bus.publish(RawEvidence(
        sourceEventId = "round-missing", type = "balance_update", layer = CaptureLayer.ECHO,
        url = "https://other.example/balance", timestampMs = 400,
        captureUnavailable = true, payloadKind = PayloadKind.NONE, priority = EvidencePriority.CRITICAL
    ))
    check(missing != null && !missing!!.analyzable, "missing round evidence should be retained but non-analyzable")
    check(setOf("roundId", "rulesVersion", "payload").all { it in missing!!.missingFields }, "coverage missing-field map incomplete")

    bus.publish(RawEvidence(
        sourceEventId = "normal-overflow", type = "http_response", layer = CaptureLayer.PRIME,
        url = "https://other.example/a", timestampMs = 500, priority = EvidencePriority.NORMAL
    ))
    val snapshot = bus.snapshot()
    check(snapshot.losses.normalDropped == 1L, "normal evidence loss counter failed")
    check(snapshot.coverage.any { it.eventType == "round_settlement" && it.partial == 1L }, "coverage map missing partial settlement")
    check(snapshot.coverage.any { it.eventType == "balance_update" && it.missing == 1L }, "coverage map missing unavailable balance")

    println("PROOFSHIELD_CAPTURE_CORE PASS accepted=${snapshot.accepted} normalDropped=${snapshot.losses.normalDropped} coverage=${snapshot.coverage.size}")
}
