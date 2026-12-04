package com.gaurishankar.pantheon

import com.gaurishankar.pantheon.proofcore.EvidenceChain
import com.gaurishankar.pantheon.proofcore.EvidenceVerifier
import com.gaurishankar.pantheon.proofcore.JcaCheckpointSigner
import com.gaurishankar.pantheon.proofcore.ProofCoverageManifest
import com.gaurishankar.pantheon.proofcore.ProofCoverageManifestCodec
import com.gaurishankar.pantheon.proofshield.DecoderLevel
import com.gaurishankar.pantheon.proofshield.FraudIntelligenceEngine
import com.gaurishankar.pantheon.proofshield.PayloadDecoder
import com.gaurishankar.pantheon.proofshield.ProofGrade
import java.security.MessageDigest

/** Runtime-safe, non-networking diagnostics. Tests isolated components without mutating live evidence. */
enum class DiagnosticCheckStatus { PASS, WARN, FAIL, NOT_AVAILABLE }

data class DiagnosticCheck(
    val id: String,
    val status: DiagnosticCheckStatus,
    val detail: String
)

data class ShieldDiagnosticReport(
    val generatedAtMs: Long,
    val checks: List<DiagnosticCheck>
) {
    val passed: Int get() = checks.count { it.status == DiagnosticCheckStatus.PASS }
    val warnings: Int get() = checks.count { it.status == DiagnosticCheckStatus.WARN }
    val failed: Int get() = checks.count { it.status == DiagnosticCheckStatus.FAIL }

    fun asText(): String = buildString {
        appendLine("Pantheon ProofShield structured self-test")
        appendLine("generatedAtMs=$generatedAtMs")
        appendLine("summary=pass:$passed warn:$warnings fail:$failed total:${checks.size}")
        checks.forEach { check ->
            appendLine("${check.status.name.padEnd(13)} ${check.id}: ${check.detail}")
        }
    }
}

object ShieldDiagnosticSelfTest {
    fun run(coordinator: ShieldCoordinator? = ShieldRuntimeHolder.peek()): ShieldDiagnosticReport {
        val checks = mutableListOf<DiagnosticCheck>()
        checks += engineLifecycleCheck()
        checks += runtimeStateCheck()
        checks += ingressIsolationCheck()
        checks += decoderIsolationCheck()
        checks += dynamicUrlIsolationCheck()
        checks += proofSemanticsIsolationCheck()
        checks += liveCoordinatorChecks(coordinator)
        return ShieldDiagnosticReport(System.currentTimeMillis(), checks)
    }

    private fun engineLifecycleCheck(): DiagnosticCheck {
        val snapshot = EngineDiagnosticsRegistry.snapshot()
        val failure = snapshot.lastFailure
        return when {
            failure != null -> DiagnosticCheck(
                "engine_lifecycle",
                DiagnosticCheckStatus.WARN,
                "lastFailure=${failure.stage}/${failure.throwableType.ifBlank { "unknown" }}: ${failure.message.take(220)}"
            )
            snapshot.lastStage?.status == EngineStageStatus.SUCCEEDED -> DiagnosticCheck(
                "engine_lifecycle", DiagnosticCheckStatus.PASS,
                "lastStage=${snapshot.lastStage.stage}; process=${snapshot.processName}; ABI=${snapshot.deviceAbi}"
            )
            else -> DiagnosticCheck(
                "engine_lifecycle", DiagnosticCheckStatus.NOT_AVAILABLE,
                "No completed browser-engine lifecycle has been recorded in this process"
            )
        }
    }

    private fun runtimeStateCheck(): DiagnosticCheck {
        val runtime = EngineDiagnosticsRegistry.snapshot().runtimeState
        val status = when {
            runtime.contains("FAILED", ignoreCase = true) -> DiagnosticCheckStatus.FAIL
            runtime.contains("READY", ignoreCase = true) -> DiagnosticCheckStatus.PASS
            else -> DiagnosticCheckStatus.WARN
        }
        return DiagnosticCheck("prime_runtime_holder", status, runtime.take(500))
    }

    private fun ingressIsolationCheck(): DiagnosticCheck = runCatching {
        ShieldEventIngress(criticalCapacity = 2, normalCapacity = 2, telemetryCapacity = 2).use { ingress ->
            check(ingress.offer(ShieldEvent(type = "telemetry_probe")))
            check(ingress.offer(ShieldEvent(type = "navigation")))
            check(ingress.offer(ShieldEvent(type = "round_settlement")))
            val order = listOfNotNull(ingress.take(20), ingress.take(20), ingress.take(20)).map { it.type }
            check(order == listOf("round_settlement", "navigation", "telemetry_probe")) {
                "unexpected priority order $order"
            }
            check(ingress.snapshot().criticalRejected == 0L)
            DiagnosticCheck("priority_ingress", DiagnosticCheckStatus.PASS, "bounded queues preserve FIFO per priority and service critical first")
        }
    }.getOrElse { DiagnosticCheck("priority_ingress", DiagnosticCheckStatus.FAIL, it.message.orEmpty().take(300)) }

    private fun decoderIsolationCheck(): DiagnosticCheck = runCatching {
        val decoded = PayloadDecoder().decode(
            ShieldEvent(
                type = "self_test_payload",
                url = "https://diagnostic.invalid/game",
                body = "{\"roundId\":\"self-test\",\"bet\":1.0,\"win\":0.0}",
                payloadKind = "JSON",
                timestampMs = 1L
            )
        )
        check(decoded.level == DecoderLevel.D1_STRUCTURED_TEXT)
        check(decoded.structured is Map<*, *>)
        check(!decoded.opaque)
        DiagnosticCheck("decoder_ladder", DiagnosticCheckStatus.PASS, "D1 JSON decoded without network access; hash=${decoded.sourceHash.take(16)}…")
    }.getOrElse { DiagnosticCheck("decoder_ladder", DiagnosticCheckStatus.FAIL, it.message.orEmpty().take(300)) }

    private fun dynamicUrlIsolationCheck(): DiagnosticCheck = runCatching {
        val engine = FraudIntelligenceEngine()
        val samples = listOf(
            "https://unregistered-one.invalid/game",
            "https://unregistered-two.invalid/provider/path",
            "https://127.0.0.1/local-test"
        )
        samples.forEachIndexed { index, url ->
            engine.observeNavigation(ShieldEvent(type = "navigation", url = url, timestampMs = index + 1L), "diagnostic-$index")
            check(engine.snapshot().providerHost.isNotBlank())
        }
        DiagnosticCheck(
            "dynamic_url_coverage",
            DiagnosticCheckStatus.PASS,
            "arbitrary navigated hosts are observed without a registration list or Shield URL setting"
        )
    }.getOrElse { DiagnosticCheck("dynamic_url_coverage", DiagnosticCheckStatus.FAIL, it.message.orEmpty().take(300)) }

    private fun proofSemanticsIsolationCheck(): DiagnosticCheck = runCatching {
        val manifest = ProofCoverageManifest(
            generatedAtMs = 1L,
            totalCanonicalEvents = 0L,
            chainedEvents = 0L,
            completeRounds = 0L,
            partialRounds = 0L,
            captureGaps = 0L,
            opaquePayloads = 0L,
            decodedPayloads = 0L,
            processResets = 0L,
            rejectedCriticalEvents = 0L,
            eventTypeCounts = emptyMap(),
            coverageCounts = emptyMap(),
            limitations = setOf("no_complete_round_evidence"),
            proofGrade = ProofGrade.P0_INCOMPLETE,
            explanation = "Diagnostic empty-chain proof"
        )
        val bytes = ProofCoverageManifestCodec.encode(manifest)
        val signer = JcaCheckpointSigner.create()
        val chain = EvidenceChain()
        val checkpoint = signer.sign(
            chain.checkpoint(signer.signerId, 2L, sha256(bytes), ProofGrade.P0_INCOMPLETE)
        )
        val result = EvidenceVerifier.verify(emptyList(), checkpoint, manifest, bytes)
        check(result.valid) { result.errors.joinToString() }
        check(result.proofGrade == ProofGrade.P0_INCOMPLETE)
        DiagnosticCheck("proof_semantics", DiagnosticCheckStatus.PASS, "signed empty chain verifies only as P0; manifest hash and signature valid")
    }.getOrElse { DiagnosticCheck("proof_semantics", DiagnosticCheckStatus.FAIL, it.message.orEmpty().take(300)) }

    private fun liveCoordinatorChecks(coordinator: ShieldCoordinator?): List<DiagnosticCheck> {
        if (coordinator == null) return listOf(
            DiagnosticCheck("live_shield", DiagnosticCheckStatus.NOT_AVAILABLE, "Shield coordinator is not active in this process")
        )
        val system = coordinator.systemSnapshot()
        val root = system.root
        val ingress = system.ingress
        val bus = system.evidenceBus
        val proof = system.proofCore
        return listOf(
            DiagnosticCheck(
                "live_snapshot_consistency",
                if (system.consistent) DiagnosticCheckStatus.PASS else DiagnosticCheckStatus.WARN,
                "revision=${system.revision}; consistent=${system.consistent}; capturedAtMs=${system.capturedAtMs}"
            ),
            DiagnosticCheck(
                "live_shield",
                when (root.engineHealth) {
                    EngineHealth.READY -> DiagnosticCheckStatus.PASS
                    EngineHealth.STARTING -> DiagnosticCheckStatus.WARN
                    EngineHealth.DEGRADED -> DiagnosticCheckStatus.WARN
                    EngineHealth.FAILED -> DiagnosticCheckStatus.FAIL
                },
                "ring=${root.ring}; engine=${root.engineHealth}; capture=${root.captureStatus}; page=${root.pageCoverage}; stage=${root.engineStage}"
            ),
            DiagnosticCheck(
                "live_ingress_loss",
                if (ingress.criticalRejected == 0L) DiagnosticCheckStatus.PASS else DiagnosticCheckStatus.FAIL,
                "queued=C${ingress.queuedCritical}/N${ingress.queuedNormal}/T${ingress.queuedTelemetry}; highWatermark=${ingress.highWatermark}; rejectedCritical=${ingress.criticalRejected}; rejectedNormal=${ingress.normalRejected}; shedTelemetry=${ingress.telemetryShed}"
            ),
            DiagnosticCheck(
                "live_evidence_coverage",
                when {
                    root.completeRounds > 0 && root.captureGaps == 0 -> DiagnosticCheckStatus.PASS
                    bus.accepted > 0 -> DiagnosticCheckStatus.WARN
                    else -> DiagnosticCheckStatus.NOT_AVAILABLE
                },
                "accepted=${bus.accepted}; completeRounds=${root.completeRounds}; partialRounds=${root.partialRounds}; gaps=${root.captureGaps}; decoder=${root.decoderLevel}; proof=${root.proofGrade}"
            ),
            DiagnosticCheck(
                "live_proofcore",
                if (proof.rejectedEvents == 0L && proof.journalWriteFailures == 0L && proof.journalFullRejections == 0L && proof.strictIntegrity) DiagnosticCheckStatus.PASS else DiagnosticCheckStatus.FAIL,
                "chained=${proof.chainedEvents}; pending=${proof.pendingEvents}; rejected=${proof.rejectedEvents}; strict=${proof.strictIntegrity}; recovered=${proof.journalRecoveredEvents}; durable=${proof.journalDurableAppends}; journalFailures=${proof.journalWriteFailures}; journalBytes=${proof.journalFileBytes}; head=${proof.chainHead.take(16)}…"
            )
        )
    }

    private fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(value).joinToString("") { "%02x".format(it) }
}
