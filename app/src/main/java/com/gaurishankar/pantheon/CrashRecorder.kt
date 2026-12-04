package com.gaurishankar.pantheon

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Minimal startup diagnostics. It performs file I/O only and never initializes Gecko or the Shield.
 * Java/Kotlin fatal exceptions are recorded; native signals such as SIGSEGV cannot be caught here,
 * so startup stage markers are also persisted to identify the last completed operation.
 */
object CrashRecorder {
    private const val TRACE_NAME = "startup_trace.log"
    private const val STATE_NAME = "startup_state.txt"
    private const val MAX_TRACE_BYTES = 256 * 1024L
    private val installed = AtomicBoolean(false)
    private val writingFatal = AtomicBoolean(false)
    private val lock = Any()

    fun install(application: Application) {
        if (!installed.compareAndSet(false, true)) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (writingFatal.compareAndSet(false, true)) {
                runCatching { recordFatal(application, thread, throwable) }
            }
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            } else {
                Process.killProcess(Process.myPid())
            }
        }
        stage(application, "application_onCreate")
    }

    fun stage(context: Context, name: String, detail: String = "") {
        val safeName = name.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(96)
        val safeDetail = detail.replace('\n', ' ').replace('\r', ' ').take(320)
        val line = "${timestamp()} pid=${Process.myPid()} process=${processName()} stage=$safeName detail=$safeDetail\n"
        synchronized(lock) {
            rotateTraceIfNeeded(context)
            runCatching { File(context.filesDir, TRACE_NAME).appendText(line) }
            runCatching { File(context.filesDir, STATE_NAME).writeText("$safeName\n$safeDetail\n") }
        }
    }

    fun recordHandled(context: Context, stage: String, throwable: Throwable): File {
        val file = newCrashFile(context)
        val body = buildString {
            appendLine("handled=true")
            appendLine("timestamp=${timestamp()}")
            appendLine("pid=${Process.myPid()}")
            appendLine("process=${processName()}")
            appendLine("stage=$stage")
            appendLine("thread=${Thread.currentThread().name}")
            appendLine("type=${throwable.javaClass.name}")
            appendLine("message=${throwable.message.orEmpty()}")
            appendLine()
            append(throwable.stackTraceToString())
        }
        runCatching { file.writeText(body) }
        stage(context, "handled_failure", "${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}")
        return file
    }

    private fun recordFatal(context: Context, thread: Thread, throwable: Throwable) {
        val file = newCrashFile(context)
        val body = buildString {
            appendLine("handled=false")
            appendLine("timestamp=${timestamp()}")
            appendLine("pid=${Process.myPid()}")
            appendLine("process=${processName()}")
            appendLine("thread=${thread.name}")
            appendLine("type=${throwable.javaClass.name}")
            appendLine("message=${throwable.message.orEmpty()}")
            appendLine("lastStartupStage=${lastStage(context).replace('\n', ' ')}")
            appendLine()
            append(throwable.stackTraceToString())
        }
        file.writeText(body)
        val pointer = File(context.filesDir, "latest_crash_path.txt")
        pointer.writeText(file.absolutePath)
    }

    fun lastStage(context: Context): String = runCatching {
        File(context.filesDir, STATE_NAME).readText().take(512)
    }.getOrDefault("")

    fun latestCrashFile(context: Context): File? {
        val explicit = runCatching {
            File(context.filesDir, "latest_crash_path.txt").takeIf(File::isFile)?.readText()?.trim()
        }.getOrNull()?.takeIf(String::isNotBlank)?.let(::File)?.takeIf(File::isFile)
        if (explicit != null) return explicit
        return context.filesDir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.name.startsWith("crash_") && it.name.endsWith(".log") }
            ?.maxByOrNull(File::lastModified)
    }

    fun diagnosticsText(context: Context): String {
        val crash = latestCrashFile(context)
        val trace = File(context.filesDir, TRACE_NAME)
        return buildString {
            appendLine("Package: ${context.packageName}")
            appendLine("Process: ${processName()}")
            appendLine("Last startup stage:")
            appendLine(lastStage(context).ifBlank { "none recorded" })
            appendLine("Crash log path: ${crash?.absolutePath ?: "none"}")
            if (crash != null) {
                appendLine("--- Latest crash ---")
                appendLine(runCatching { crash.readText().takeLast(24_000) }.getOrDefault("unreadable"))
            }
            if (trace.isFile) {
                appendLine("--- Startup trace ---")
                appendLine(runCatching { trace.readText().takeLast(24_000) }.getOrDefault("unreadable"))
            }
        }
    }

    private fun newCrashFile(context: Context): File {
        val file = File(context.filesDir, "crash_${System.currentTimeMillis()}.log")
        runCatching { File(context.filesDir, "latest_crash_path.txt").writeText(file.absolutePath) }
        return file
    }

    private fun rotateTraceIfNeeded(context: Context) {
        val trace = File(context.filesDir, TRACE_NAME)
        if (trace.length() <= MAX_TRACE_BYTES) return
        val tail = runCatching { trace.readText().takeLast((MAX_TRACE_BYTES / 2).toInt()) }.getOrDefault("")
        runCatching { trace.writeText(tail) }
    }

    private fun processName(): String = if (Build.VERSION.SDK_INT >= 28) {
        Application.getProcessName()
    } else {
        "pid-${Process.myPid()}"
    }

    private fun timestamp(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date())
}
