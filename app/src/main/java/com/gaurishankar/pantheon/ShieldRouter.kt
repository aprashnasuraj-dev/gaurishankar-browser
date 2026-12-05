package com.gaurishankar.pantheon

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hydra routing policy. This class has no GeckoView imports and can be compiled without Gecko.
 */
class ShieldRouter(
    private val coordinator: ShieldCoordinator,
    private val primeFactory: () -> BrowserEngine?,
    private val echoFactory: () -> BrowserEngine,
    private val beacon: BeaconMonitor,
    initialDesktopMode: Boolean = false
) {
    // The router owns the active engine until an explicit switch or destroy.
    private var activeEngine: BrowserEngine? = null
    private val routing = AtomicBoolean(false)
    var desktopMode: Boolean = initialDesktopMode
        private set

    fun setDesktopMode(enabled: Boolean) {
        if (desktopMode == enabled) return
        activeEngine?.setDesktopMode(enabled, reloadPage = true)
        desktopMode = enabled
    }

    fun start(initialUrl: String): ShieldRing {
        beacon.start()
        return routePrimeOrEcho(initialUrl)
    }

    fun routePrimeOrEcho(initialUrl: String): ShieldRing {
        if (!routing.compareAndSet(false, true)) return activeEngine?.ring ?: ShieldRing.BEACON
        EngineDiagnosticsRegistry.started(null, EngineStage.ROUTER_START, "Hydra routing started")
        coordinator.recordEngineStage("router_start", "Hydra routing started")
        try {
            EngineDiagnosticsRegistry.started(ShieldRing.PRIME, EngineStage.PRIME_FACTORY, "Creating Prime engine")
            val primeResult = runCatching { primeFactory() }
            val prime = primeResult.getOrNull()
            primeResult.exceptionOrNull()?.let { error ->
                EngineDiagnosticsRegistry.failed(ShieldRing.PRIME, EngineStage.PRIME_FACTORY, error)
                coordinator.recordEngineFailure("prime_factory", error)
            }
            if (prime != null) {
                EngineDiagnosticsRegistry.succeeded(ShieldRing.PRIME, EngineStage.PRIME_FACTORY, "Prime engine object created")
                val first = runCatching { prime.setDesktopMode(desktopMode); prime.start(initialUrl).getOrThrow() }
                if (first.isSuccess) {
                    EngineDiagnosticsRegistry.succeeded(ShieldRing.PRIME, EngineStage.PRIME_READY, "Prime engine started")
                    return activate(prime, "Prime Gecko engine active")
                }
                val error = first.exceptionOrNull() ?: IllegalStateException("Prime start returned failure without cause")
                EngineDiagnosticsRegistry.failed(ShieldRing.PRIME, EngineStage.PRIME_READY, error, "Prime startup failed")
                coordinator.recordEngineFailure("prime_start", error)
                dispose(prime)
            }
            // GeckoRuntime is process-singleton state. A partial constructor failure must never be
            // retried in this process; Echo remains active and the UI can request a process restart.
            return activateEcho(initialUrl, "Prime unavailable; Echo WebView Shield active")
        } finally {
            routing.set(false)
        }
    }

    fun routeEcho(initialUrl: String, reason: String): ShieldRing {
        if (!routing.compareAndSet(false, true)) return activeEngine?.ring ?: ShieldRing.BEACON
        return try {
            val previous = activeEngine
            activeEngine = null
            previous?.let(::dispose)
            activateEcho(initialUrl, reason)
        } finally {
            routing.set(false)
        }
    }

    private fun activateEcho(initialUrl: String, reason: String): ShieldRing {
        EngineDiagnosticsRegistry.started(ShieldRing.ECHO, EngineStage.ECHO_CREATE, "Creating Echo WebView engine")
        val echoResult = runCatching { echoFactory() }
        val echo = echoResult.getOrNull()
        echoResult.exceptionOrNull()?.let { error ->
            EngineDiagnosticsRegistry.failed(ShieldRing.ECHO, EngineStage.ECHO_CREATE, error)
            coordinator.recordEngineFailure("echo_factory", error)
        }
        if (echo != null) {
            val started = runCatching { echo.setDesktopMode(desktopMode); echo.start(initialUrl).getOrThrow() }
            if (started.isSuccess) {
                EngineDiagnosticsRegistry.succeeded(ShieldRing.ECHO, EngineStage.ECHO_READY, "Echo engine started")
                return activate(echo, reason)
            }
            val error = started.exceptionOrNull() ?: IllegalStateException("Echo start returned failure without cause")
            EngineDiagnosticsRegistry.failed(ShieldRing.ECHO, EngineStage.ECHO_READY, error)
            coordinator.recordEngineFailure("echo_start", error)
            dispose(echo)
        }
        activeEngine = null
        EngineDiagnosticsRegistry.degraded(ShieldRing.BEACON, EngineStage.BEACON_READY, "Browser engines unavailable")
        coordinator.activateRing(ShieldRing.BEACON, "Browser engines unavailable; Beacon monitoring active")
        return ShieldRing.BEACON
    }

    private fun activate(engine: BrowserEngine, message: String): ShieldRing {
        activeEngine?.takeIf { it !== engine }?.let(::dispose)
        activeEngine = engine
        coordinator.activateRing(engine.ring, message)
        return engine.ring
    }

    fun active(): BrowserEngine? = activeEngine
    fun navigate(url: String) = activeEngine?.navigate(url)
    fun goBack(): Boolean = activeEngine?.goBack() == true
    fun goForward(): Boolean = activeEngine?.goForward() == true
    fun reload() = activeEngine?.reload()
    fun onTouchEvent(event: android.view.MotionEvent) {
        beacon.recordTouch(event)
        activeEngine?.onTouchEvent(event)
    }
    private fun dispose(engine: BrowserEngine) {
        runCatching { engine.destroy() }.onFailure { coordinator.recordEngineFailure("engine_destroy", it) }
    }
    fun destroy() {
        val previous = activeEngine
        activeEngine = null
        previous?.let(::dispose)
        beacon.stop()
    }
}
