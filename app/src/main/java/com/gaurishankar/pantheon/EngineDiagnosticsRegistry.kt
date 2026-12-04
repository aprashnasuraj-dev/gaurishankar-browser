package com.gaurishankar.pantheon

import android.content.Context
import android.os.Build
import android.os.Process
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicLong

/**
 * Gecko-free, process-safe record of browser-engine startup and capture lifecycle stages.
 *
 * The registry intentionally stores bounded summaries and stack traces, never cookies, request
 * headers, response bodies, or credentials. It is available to Echo-only builds and incident
 * export even when Prime fails before a Gecko object is fully constructed.
 */
enum class EngineStage {
    ROUTER_START,
    PRIME_FACTORY,
    PRIME_VIEW_CREATE,
    PRIME_RUNTIME_CREATE,
    PRIME_ROOT_SESSION,
    PRIME_SESSION_CONFIGURE,
    PRIME_VIEW_ATTACH,
    PRIME_EXTENSION_INSTALL,
    PRIME_EXTENSION_BIND,
    PRIME_FIRST_NAVIGATION,
    PRIME_READY,
    ECHO_CREATE,
    ECHO_BRIDGE_ATTACH,
    ECHO_FIRST_NAVIGATION,
    ECHO_READY,
    BEACON_READY,
    DESTROYED
}

enum class EngineStageStatus { STARTED, SUCCEEDED, FAILED, DEGRADED }

data class EngineDiagnosticEvent(
    val sequence: Long,
    val timestampMs: Long,
    val processId: Int,
    val thread: String,
    val ring: ShieldRing?,
    val stage: EngineStage,
    val status: EngineStageStatus,
    val message: String,
    val throwableType: String = "",
    val stackTrace: String = ""
)

data class EngineDiagnosticsSnapshot(
    val processId: Int,
    val processName: String,
    val deviceAbi: String,
    val supportedAbis: List<String>,
    val sdkInt: Int,
    val runtimeState: String,
    val lastStage: EngineDiagnosticEvent?,
    val lastFailure: EngineDiagnosticEvent?,
    val events: List<EngineDiagnosticEvent>
) {
    fun asText(): String = buildString {
        appendLine("processId=$processId")
        appendLine("processName=$processName")
        appendLine("deviceAbi=$deviceAbi")
        appendLine("supportedAbis=${supportedAbis.joinToString()}")
        appendLine("sdkInt=$sdkInt")
        appendLine("runtimeState=$runtimeState")
        appendLine("lastStage=${lastStage?.stage ?: "none"} ${lastStage?.status ?: ""} ${lastStage?.message.orEmpty()}")
        appendLine("lastFailure=${lastFailure?.throwableType.orEmpty()} ${lastFailure?.message.orEmpty()}")
        appendLine("--- Engine lifecycle ---")
        events.forEach { event ->
            append(event.sequence).append(' ')
                .append(event.timestampMs).append(' ')
                .append(event.ring?.name ?: "NONE").append(' ')
                .append(event.stage.name).append(' ')
                .append(event.status.name).append(' ')
                .appendLine(event.message)
            if (event.stackTrace.isNotBlank()) appendLine(event.stackTrace)
        }
    }
}

object EngineDiagnosticsRegistry {
    private const val MAX_EVENTS = 96
    private const val MAX_MESSAGE = 600
    private const val MAX_STACK = 16_000
    private val sequence = AtomicLong(0L)
    private val events = ArrayDeque<EngineDiagnosticEvent>(MAX_EVENTS)
    @Volatile private var appContext: Context? = null

    fun configure(context: Context) {
        appContext = context.applicationContext
    }

    fun started(ring: ShieldRing?, stage: EngineStage, message: String = "") =
        record(ring, stage, EngineStageStatus.STARTED, message, null)

    fun succeeded(ring: ShieldRing?, stage: EngineStage, message: String = "") =
        record(ring, stage, EngineStageStatus.SUCCEEDED, message, null)

    fun degraded(ring: ShieldRing?, stage: EngineStage, message: String) =
        record(ring, stage, EngineStageStatus.DEGRADED, message, null)

    fun failed(ring: ShieldRing?, stage: EngineStage, error: Throwable, message: String = error.message.orEmpty()) =
        record(ring, stage, EngineStageStatus.FAILED, message, error)

    @Synchronized
    private fun record(
        ring: ShieldRing?,
        stage: EngineStage,
        status: EngineStageStatus,
        message: String,
        error: Throwable?
    ) {
        val event = EngineDiagnosticEvent(
            sequence = sequence.incrementAndGet(),
            timestampMs = System.currentTimeMillis(),
            processId = Process.myPid(),
            thread = Thread.currentThread().name.take(120),
            ring = ring,
            stage = stage,
            status = status,
            message = message.replace('\n', ' ').replace('\r', ' ').take(MAX_MESSAGE),
            throwableType = error?.javaClass?.name.orEmpty().take(240),
            stackTrace = error?.stackTraceToString().orEmpty().take(MAX_STACK)
        )
        while (events.size >= MAX_EVENTS) events.removeFirst()
        events.addLast(event)
        appContext?.let { context ->
            CrashRecorder.stage(context, "engine_${stage.name.lowercase()}", "${status.name}: ${event.message}")
            if (error != null) runCatching { CrashRecorder.recordHandled(context, "engine_${stage.name.lowercase()}", error) }
        }
    }

    @Synchronized
    fun snapshot(): EngineDiagnosticsSnapshot {
        val copy = events.toList()
        return EngineDiagnosticsSnapshot(
            processId = Process.myPid(),
            processName = runCatching {
                if (Build.VERSION.SDK_INT >= 28) android.app.Application.getProcessName() else "pid-${Process.myPid()}"
            }.getOrDefault("pid-${Process.myPid()}"),
            deviceAbi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            sdkInt = Build.VERSION.SDK_INT,
            runtimeState = BrowserRuntimeHolderState.summary(),
            lastStage = copy.lastOrNull(),
            lastFailure = copy.lastOrNull { it.status == EngineStageStatus.FAILED },
            events = copy
        )
    }
}
