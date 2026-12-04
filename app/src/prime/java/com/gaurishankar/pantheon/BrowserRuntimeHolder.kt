package com.gaurishankar.pantheon

import android.content.Context
import java.util.concurrent.atomic.AtomicInteger
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings

/**
 * Exact-once GeckoRuntime owner for the isolated :browser process.
 *
 * GeckoView may reserve its process singleton before the runtime constructor returns. Therefore a
 * failed/partial constructor is terminal for this process: we never call shutdown()+create() and
 * never invoke a second constructor. A Prime retry must restart the isolated browser process.
 */
object BrowserRuntimeHolder {
    private enum class State { NEW, CREATING, READY, FAILED }

    @Volatile private var runtime: GeckoRuntime? = null
    @Volatile private var state = State.NEW
    @Volatile private var failure: Throwable? = null
    private val constructorAttempts = AtomicInteger(0)

    @Synchronized
    fun getRuntime(context: Context): GeckoRuntime {
        runtime?.let { return it }
        check(state == State.NEW) {
            "GeckoRuntime unavailable after state=$state; a new :browser process is required"
        }

        state = State.CREATING
        constructorAttempts.incrementAndGet()
        BrowserRuntimeHolderState.update("CREATING attempt=${constructorAttempts.get()}")
        return try {
            val settings = GeckoRuntimeSettings.Builder()
                .javaScriptEnabled(true)
                .consoleOutput(false)
                .debugLogging(false)
                .remoteDebuggingEnabled(false)
                .lowMemoryDetection(true)
                .build()
            GeckoRuntime.create(context.applicationContext, settings).also {
                runtime = it
                state = State.READY
                BrowserRuntimeHolderState.update("READY attempt=${constructorAttempts.get()}")
            }
        } catch (error: Throwable) {
            failure = error
            state = State.FAILED
            BrowserRuntimeHolderState.update("FAILED attempt=${constructorAttempts.get()} ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            throw error
        }
    }

    fun constructorAttemptCount(): Int = constructorAttempts.get()
    fun hasOwnedRuntime(): Boolean = runtime != null
    fun isTerminalFailure(): Boolean = state == State.FAILED
    fun stateName(): String = state.name
    fun failureSummary(): String = failure?.let { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }.orEmpty()
}
