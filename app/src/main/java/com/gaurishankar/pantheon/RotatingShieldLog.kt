package com.gaurishankar.pantheon

import android.content.Context
import java.io.File
import java.time.Instant
import kotlinx.coroutines.launch

/** All evidence writes share the one serialized Shield I/O worker. */
class RotatingShieldLog(
    context: Context,
    private val epochs: EvidenceEpochManager
) {
    private val directory = File(context.filesDir, "shield-logs").apply { mkdirs() }
    private val active = File(directory, "shield-error.log")
    private val rotated = File(directory, "shield-error.1.log")

    fun record(module: ModuleId, error: Throwable) {
        write("ERROR", module.name, "${error.javaClass.simpleName}: ${error.message}")
    }

    fun recordFinding(module: ModuleId, message: String) {
        write("FINDING", module.name, message)
    }

    fun recordSystem(message: String) {
        write("SYSTEM", "COORDINATOR", message)
    }

    fun activeLogPath(): String = active.absolutePath

    private fun write(kind: String, source: String, message: String) {
        ShieldDispatchers.ioScope.launch {
            runCatching {
                rotateIfNeeded()
                val epoch = epochs.current()
                val line = "${Instant.now()} Epoch:${epoch.id} index=${epoch.index} $kind $source ${message.replace('\n', ' ')}\n"
                active.appendText(line.take(MAX_LINE_CHARS))
                rotateIfNeeded()
            }
        }
    }

    private fun rotateIfNeeded() {
        if (active.length() < PER_FILE_MAX_BYTES) return
        if (rotated.exists()) rotated.delete()
        if (!active.renameTo(rotated)) active.delete()
    }

    companion object {
        private const val TOTAL_MAX_BYTES = 1_048_576L
        private const val PER_FILE_MAX_BYTES = TOTAL_MAX_BYTES / 2
        private const val MAX_LINE_CHARS = 2_048
    }
}
