package com.gaurishankar.pantheon

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** Native utility requested for deterministic journey-stable canvas privacy noise. */
object ShivaCanvasNoise {
    fun applyCanvasNoise(canvas: Canvas, journeyId: String) {
        val bounds = canvas.clipBounds
        if (bounds.width() <= 0 || bounds.height() <= 0) return
        val digest = digest(journeyId)
        val x = bounds.left + (digest[0].toInt() and 0xff) % bounds.width()
        val y = bounds.top + (digest[1].toInt() and 0xff) % bounds.height()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(
                1,
                digest[2].toInt() and 0xff,
                digest[3].toInt() and 0xff,
                digest[4].toInt() and 0xff
            )
            strokeWidth = 1f
        }
        canvas.drawPoint(x.toFloat(), y.toFloat(), paint)
    }

    fun seedForJourney(journeyId: String): Int {
        val bytes = digest(journeyId)
        return ((bytes[0].toInt() and 0xff) shl 24) or
            ((bytes[1].toInt() and 0xff) shl 16) or
            ((bytes[2].toInt() and 0xff) shl 8) or
            (bytes[3].toInt() and 0xff)
    }

    private fun digest(value: String): ByteArray = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(StandardCharsets.UTF_8))
}

data class ShivaPersona(
    val journeyId: String,
    val hardwareConcurrency: Int = 4,
    val deviceMemoryBucket: String = "medium",
    val platformFamily: String = "Linux armv8l",
    val screenBucket: String = "1080p",
    val timezoneBucket: String = "UTC",
    val webglRenderer: String = "Google SwiftShader",
    val webglVendor: String = "Google Inc.",
    val canvasNoiseSeed: Int = ShivaCanvasNoise.seedForJourney(journeyId)
)

class ShivaController(
    private val stateStore: ShieldStateStore,
    errorSink: (ModuleId, Throwable) -> Unit
) : ShieldModule(ModuleId.SHIVA, errorSink) {
    @Volatile private var activePersona: ShivaPersona? = null
    private val reads = arrayOfNulls<String>(100)
    private val readTimes = LongArray(100)
    private var nextRead = 0
    private var readCount = 0
    private var extensionReady = false
    private var burstAlerted = false

    fun onExtensionReady() = protect {
        extensionReady = true
        stateStore.setModule(ModuleId.SHIVA, ModuleHealth.ACTIVE)
    }

    fun onExtensionUnavailable() = protect {
        extensionReady = false
        stateStore.setModule(ModuleId.SHIVA, ModuleHealth.WARNING)
    }

    @Synchronized
    fun personaFor(journeyId: String): ShivaPersona? = protect {
        val current = activePersona
        if (current == null || current.journeyId != journeyId) {
            activePersona = ShivaPersona(journeyId = journeyId)
            clearReads()
        }
        activePersona!!
    }

    fun onFingerprintRead(api: String, timestampMs: Long) = protect {
        reads[nextRead] = api.take(96)
        readTimes[nextRead] = timestampMs.coerceAtLeast(0L)
        nextRead = (nextRead + 1) % reads.size
        if (readCount < reads.size) readCount++
        if (extensionReady) stateStore.setModule(ModuleId.SHIVA, ModuleHealth.ACTIVE)

        val cutoff = timestampMs - 2_000L
        var recent = 0
        for (index in 0 until readCount) if (readTimes[index] >= cutoff) recent++
        if (recent >= 12 && !burstAlerted) {
            burstAlerted = true
            stateStore.alert("Shiva observed a burst of fingerprint API reads; journey-stable canvas noise remains active.")
        }
    }

    @Synchronized
    fun resetForJourney(journeyId: String) {
        resetBreaker()
        activePersona = ShivaPersona(journeyId = journeyId)
        clearReads()
    }

    @Synchronized
    fun resetAnalysisKeepPersona() {
        resetBreaker()
        clearReads()
    }

    fun fingerprintReadCount(): Int = readCount
    fun isExtensionReady(): Boolean = extensionReady

    override fun onBypassed() {
        stateStore.setModule(ModuleId.SHIVA, ModuleHealth.WARNING)
    }

    private fun clearReads() {
        reads.fill(null)
        readTimes.fill(0L)
        nextRead = 0
        readCount = 0
        burstAlerted = false
    }
}
