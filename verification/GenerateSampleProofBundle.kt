import com.gaurishankar.pantheon.proofcore.*
import com.gaurishankar.pantheon.proofshield.*
import java.nio.file.Path

private fun sample(sequence: Long, type: String, roundId: String, payloadHash: String) = CanonicalEvidence(
    sequence = sequence,
    sourceEventId = "sample-$sequence",
    type = type,
    layer = CaptureLayer.PRIME,
    sessionId = "sample-session",
    journeyId = "sample-journey",
    frameId = "top",
    documentId = "sample-document",
    roundId = roundId,
    rulesVersion = "rules-sample-v1",
    requestId = "sample-request-$sequence",
    url = "https://sanitized.invalid/$type",
    timestampMs = 1_700_000_000_000L + sequence,
    payloadKind = PayloadKind.METADATA_ONLY,
    payloadHash = payloadHash,
    capturedBytes = 0,
    originalBytes = 0,
    truncated = false,
    priority = EvidencePriority.CRITICAL,
    coverage = CoverageState.COMPLETE,
    analyzable = true,
    missingFields = emptySet(),
    websocket = null,
    attributes = mapOf("sanitized" to "true", "sample" to type)
)

fun main(args: Array<String>) {
    require(args.size == 1) { "output path required" }
    val chain = EvidenceChain()
    chain.append(sample(1, "round_commitment", "sample-round-1", "11".repeat(32)))
    chain.append(sample(2, "round_reveal", "sample-round-1", "22".repeat(32)))
    chain.append(sample(3, "round_settlement", "sample-round-1", "33".repeat(32)))
    val signer = JcaCheckpointSigner.create()
    val signed = signer.sign(chain.checkpoint(signer.signerId, 1_700_000_000_100L))
    val output = Path.of(args[0])
    ProofBundle.write(output, chain.snapshot(), signed)
    val result = EvidenceVerifier.verify(output)
    require(result.valid) { "sample verification failed: ${result.errors}" }
    println("PROOFCORE_SAMPLE PASS path=$output events=${result.verifiedEvents}")
}
