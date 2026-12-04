import com.gaurishankar.pantheon.proofcore.*
import com.gaurishankar.pantheon.proofshield.*
import java.nio.file.Files

private fun check(value: Boolean, message: String) { if (!value) error(message) }

private fun evidence(sequence: Long, round: String, winHash: String) = CanonicalEvidence(
    sequence = sequence,
    sourceEventId = "event-$sequence",
    type = "round_settlement",
    layer = CaptureLayer.PRIME,
    sessionId = "session-1",
    journeyId = "journey-1",
    frameId = "top",
    documentId = "document-1",
    roundId = round,
    rulesVersion = "rules-9",
    requestId = "request-$sequence",
    url = "https://fixture.test/settlement",
    timestampMs = 1000L + sequence,
    payloadKind = PayloadKind.JSON,
    payloadHash = winHash,
    capturedBytes = 128,
    originalBytes = 128,
    truncated = false,
    priority = EvidencePriority.CRITICAL,
    coverage = CoverageState.COMPLETE,
    analyzable = true,
    missingFields = emptySet(),
    websocket = null,
    attributes = mapOf("bet" to "2", "win" to sequence.toString())
)

fun main() {
    val coordinator = ProofCoreCoordinator(queueCapacity = 8)
    try {
        check(coordinator.submit(evidence(1, "round-1", "aa".repeat(32))), "event 1 rejected")
        check(coordinator.submit(evidence(2, "round-2", "bb".repeat(32))), "event 2 rejected")
        check(coordinator.submit(evidence(3, "round-3", "cc".repeat(32))), "event 3 rejected")
        check(coordinator.awaitIdle(), "coordinator did not drain")
        val signer = JcaCheckpointSigner.create()
        val checkpoint = coordinator.signCheckpoint(signer, 2_000L)
        val entries = coordinator.entries()
        val valid = EvidenceVerifier.verify(entries, checkpoint)
        check(valid.valid && valid.chainValid && valid.signatureValid, "valid chain rejected: ${valid.errors}")

        val changed = entries.toMutableList().apply {
            val original = this[1]
            this[1] = original.copy(evidence = original.evidence.copy(roundId = "round-TAMPERED"))
        }
        check(!EvidenceVerifier.verify(changed, checkpoint).valid, "changed event was accepted")
        check(!EvidenceVerifier.verify(entries.drop(1), checkpoint).valid, "deleted event was accepted")
        check(!EvidenceVerifier.verify(listOf(entries[1], entries[0], entries[2]), checkpoint).valid, "reordered events were accepted")
        val forgedCheckpoint = checkpoint.copy(checkpoint = checkpoint.checkpoint.copy(eventCount = 99))
        check(!EvidenceVerifier.verify(entries, forgedCheckpoint).valid, "modified checkpoint was accepted")

        val bundle = Files.createTempFile("pantheon-proofcore-", ".zip")
        ProofBundle.write(bundle, entries, checkpoint)
        val bundleResult = EvidenceVerifier.verify(bundle)
        check(bundleResult.valid, "written bundle did not verify: ${bundleResult.errors}")
        val size = Files.size(bundle)
        check(size > 500, "bundle unexpectedly small")
        println("PROOFCORE_TAMPER PASS events=${entries.size} bundleBytes=$size signer=${checkpoint.checkpoint.signerId} security=${checkpoint.securityLevel}")
        Files.deleteIfExists(bundle)
    } finally {
        coordinator.close()
    }
}
