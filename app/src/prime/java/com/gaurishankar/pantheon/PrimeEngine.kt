package com.gaurishankar.pantheon

import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.FrameLayout
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension

/** Gecko-backed Prime ring. All Gecko references are isolated in this file. */
class PrimeEngine(
    private val frame: FrameLayout,
    private val host: BrowserEngineHost,
    private val coordinator: ShieldCoordinator
) : BrowserEngine {
    override val ring: ShieldRing = ShieldRing.PRIME
    private var view: GeckoView? = null
    private var runtime: GeckoRuntime? = null
    private var current: GeckoSession? = null
    private var extension: WebExtension? = null
    private val configured = Collections.newSetFromMap(IdentityHashMap<GeckoSession, Boolean>())
    private val extensionStarted = AtomicBoolean(false)
    private val extensionResolved = AtomicBoolean(false)
    private var lastUrl = "about:blank"
    private val handler = Handler(Looper.getMainLooper())

    override fun start(initialUrl: String): Result<Unit> {
        var stage = EngineStage.PRIME_VIEW_CREATE
        return runCatching {
            coordinator.recordEngineStage("prime_view_create", "Creating GeckoView")
            EngineDiagnosticsRegistry.started(ring, stage, "Creating GeckoView")
            val geckoView = GeckoView(frame.context)
            EngineDiagnosticsRegistry.succeeded(ring, stage, "GeckoView created")

            stage = EngineStage.PRIME_RUNTIME_CREATE
            coordinator.recordEngineStage("prime_runtime_create", "Creating or reusing GeckoRuntime")
            EngineDiagnosticsRegistry.started(ring, stage, BrowserRuntimeHolderState.summary())
            val activeRuntime = BrowserRuntimeHolder.getRuntime(frame.context)
            runtime = activeRuntime
            EngineDiagnosticsRegistry.succeeded(ring, stage, BrowserRuntimeHolderState.summary())

            stage = EngineStage.PRIME_ROOT_SESSION
            coordinator.recordEngineStage("prime_root_session", "Resolving root GeckoSession")
            EngineDiagnosticsRegistry.started(ring, stage, "Resolving root GeckoSession")
            val root = BrowserSessionHolder.root(activeRuntime)
            EngineDiagnosticsRegistry.succeeded(ring, stage, "Root GeckoSession ready")

            stage = EngineStage.PRIME_SESSION_CONFIGURE
            coordinator.recordEngineStage("prime_session_configure", "Installing GeckoSession delegates")
            configure(root)
            EngineDiagnosticsRegistry.succeeded(ring, stage, "Session delegates installed")

            stage = EngineStage.PRIME_VIEW_ATTACH
            coordinator.recordEngineStage("prime_view_attach", "Attaching GeckoView")
            frame.addView(geckoView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            view = geckoView
            attach(BrowserSessionHolder.current(activeRuntime))
            EngineDiagnosticsRegistry.succeeded(ring, stage, "GeckoView attached")

            stage = EngineStage.PRIME_EXTENSION_BIND
            ShieldExtensionManager.readyExtension()?.let { installed ->
                extension = installed
                BrowserSessionHolder.snapshot().forEach { session ->
                    configure(session)
                    ShieldExtensionManager.bind(installed, session, coordinator)
                }
                extensionStarted.set(true)
                extensionResolved.set(true)
                coordinator.markExtensionReady()
                EngineDiagnosticsRegistry.succeeded(ring, stage, "Existing Shield extension bound")
            }

            stage = EngineStage.PRIME_FIRST_NAVIGATION
            coordinator.recordEngineStage("prime_first_navigation", initialUrl.take(180))
            if (BrowserSessionHolder.consumeInitialLoad()) {
                lastUrl = initialUrl
                root.loadUri(initialUrl)
            }
            EngineDiagnosticsRegistry.succeeded(ring, stage, "Initial navigation dispatched")
        }.onFailure { error ->
            EngineDiagnosticsRegistry.failed(ring, stage, error, "Prime failed at ${stage.name}")
            coordinator.recordEngineFailure(stage.name.lowercase(), error)
        }
    }

    override fun navigate(url: String) {
        lastUrl = url
        current?.loadUri(url)
    }

    override fun goBack(): Boolean {
        val session = current ?: return false
        session.goBack()
        return true
    }

    override fun goForward(): Boolean { current?.goForward(); return current != null }
    override fun reload() { current?.reload() }

    override fun destroy() {
        handler.removeCallbacksAndMessages(null)
        view?.let { geckoView ->
            runCatching { if (geckoView.session != null) geckoView.releaseSession() }
            if (geckoView.parent === frame) frame.removeView(geckoView)
        }
        current?.setFocused(false)
        view = null
        current = null
    }

    private fun configure(session: GeckoSession) {
        if (!configured.add(session)) return
        val activeRuntime = runtime ?: error("Prime runtime missing")
        session.setNavigationDelegate(object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                permissions: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean
            ) {
                url?.let { resolved ->
                    lastUrl = resolved
                    coordinator.observeNavigation(resolved)
                    if (session === current) host.onEngineLocation(resolved)
                }
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
                val child = BrowserSessionHolder.newChild(activeRuntime)
                configure(child)
                extension?.let { ShieldExtensionManager.bind(it, child, coordinator) }
                handler.post { attach(child) }
                return GeckoResult.fromValue(child)
            }
        })
        session.setProgressDelegate(object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                if (session === current) host.onEngineProgress(5, true)
                scheduleExtensionInstall()
            }
            override fun onProgressChange(session: GeckoSession, progress: Int) {
                if (session === current) host.onEngineProgress(progress.coerceIn(0, 100), progress < 100)
            }
            override fun onPageStop(session: GeckoSession, success: Boolean) {
                if (session === current) host.onEngineProgress(100, false)
            }
        })
        session.setContentDelegate(object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) = Unit
            override fun onCloseRequest(session: GeckoSession) {
                BrowserSessionHolder.close(session)?.let { previous -> handler.post { attach(previous) } }
            }
            override fun onCrash(session: GeckoSession) {
                host.onPrimeFailure(IllegalStateException("Gecko content process crashed"))
            }
        })
    }

    private fun attach(session: GeckoSession) {
        val geckoView = view ?: error("Prime GeckoView missing")
        if (geckoView.session != null) runCatching { geckoView.releaseSession() }
        current?.setActive(false)
        current = session
        geckoView.setSession(session)
        session.setActive(true)
        session.setFocused(true)
    }

    private fun scheduleExtensionInstall() {
        val activeRuntime = runtime ?: return
        if (!extensionStarted.compareAndSet(false, true)) return
        EngineDiagnosticsRegistry.started(ring, EngineStage.PRIME_EXTENSION_INSTALL, "Installing Shield extension")
        coordinator.recordEngineStage("prime_extension_install", "Installing Shield extension")
        handler.postDelayed({
            ShieldExtensionManager.ensureInstalled(activeRuntime) { result ->
                handler.post {
                    if (!extensionResolved.compareAndSet(false, true)) return@post
                    result.onSuccess { installed ->
                        extension = installed
                        BrowserSessionHolder.snapshot().forEach { session ->
                            configure(session)
                            ShieldExtensionManager.bind(installed, session, coordinator)
                        }
                        coordinator.markExtensionReady()
                        EngineDiagnosticsRegistry.succeeded(ring, EngineStage.PRIME_EXTENSION_BIND, "Shield extension bound to active sessions")
                    }.onFailure { error ->
                        EngineDiagnosticsRegistry.failed(ring, EngineStage.PRIME_EXTENSION_INSTALL, error)
                        coordinator.markPrimeObservationUnavailable(error.message ?: "extension installation failed")
                        host.onPrimeFailure(error)
                    }
                }
            }
        }, 100L)
        handler.postDelayed({
            if (extensionResolved.compareAndSet(false, true)) {
                val error = IllegalStateException("Prime extension not ready within 650 ms")
                EngineDiagnosticsRegistry.failed(ring, EngineStage.PRIME_EXTENSION_INSTALL, error)
                coordinator.markPrimeObservationUnavailable(error.message.orEmpty())
                host.onPrimeFailure(error)
            }
        }, 650L)
    }
}
