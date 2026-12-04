package com.gaurishankar.browser.engine.gecko

import android.content.Context
import android.os.Looper
import com.gaurishankar.browser.kernel.BrowserEngine
import com.gaurishankar.browser.kernel.BrowserRequest
import com.gaurishankar.browser.kernel.EngineEvent
import com.gaurishankar.browser.kernel.EngineEventSink
import com.gaurishankar.browser.kernel.EngineTab
import com.gaurishankar.browser.model.SecurityInfo
import com.gaurishankar.browser.model.SecurityLevel
import java.util.UUID
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView

/**
 * Gecko-only engine adapter. Product policy, persistence and feature logic intentionally stay out
 * of this module. A single adapter owns one GeckoRuntime and a session per live tab.
 */
class GeckoEngineAdapter(
    context: Context,
    private val sink: EngineEventSink,
) : BrowserEngine {
    private val appContext = context.applicationContext
    private val runtime: GeckoRuntime by lazy {
        GeckoRuntime.create(
            appContext,
            GeckoRuntimeSettings.Builder()
                .javaScriptEnabled(true)
                .remoteDebuggingEnabled(false)
                .consoleOutput(false)
                .debugLogging(false)
                .lowMemoryDetection(true)
                .build(),
        )
    }
    private val sessions = linkedMapOf<String, GeckoSession>()
    private val attachedViews = linkedMapOf<String, GeckoView>()

    override fun createTab(privateMode: Boolean): EngineTab {
        requireMainThread()
        val id = UUID.randomUUID().toString()
        val settings = GeckoSessionSettings.Builder()
            .usePrivateMode(privateMode)
            .suspendMediaWhenInactive(true)
            .build()
        val session = GeckoSession(settings)
        configure(id, session)
        session.open(runtime)
        sessions[id] = session
        return EngineTab(id, privateMode)
    }

    override fun load(tabId: String, request: BrowserRequest) {
        requireMainThread()
        require(request.url.isNotBlank()) { "Navigation URL must not be blank" }
        session(tabId).loadUri(request.url)
    }

    override fun setActive(tabId: String, active: Boolean) {
        requireMainThread()
        session(tabId).setActive(active)
    }

    override fun setFocused(tabId: String, focused: Boolean) {
        requireMainThread()
        session(tabId).setFocused(focused)
    }

    override fun restoreState(tabId: String, serializedState: String): Boolean {
        requireMainThread()
        if (serializedState.isBlank()) return false
        val state = GeckoSession.SessionState.fromString(serializedState) ?: return false
        session(tabId).restoreState(state)
        return true
    }

    override fun close(tabId: String) {
        requireMainThread()
        attachedViews.remove(tabId)?.let { view ->
            if (view.session != null) view.releaseSession()
        }
        sessions.remove(tabId)?.close()
    }

    /** UI binding remains Gecko-specific but is isolated here rather than leaking through kernel. */
    fun attach(tabId: String, view: GeckoView) {
        requireMainThread()
        val target = session(tabId)

        attachedViews[tabId]?.takeIf { it !== view }?.let { oldView ->
            if (oldView.session === target) oldView.releaseSession()
        }

        val previousTab = attachedViews.entries.firstOrNull { it.value === view && it.key != tabId }?.key
        if (previousTab != null) {
            attachedViews.remove(previousTab)
            if (view.session != null) view.releaseSession()
            sessions[previousTab]?.setFocused(false)
            sessions[previousTab]?.setActive(false)
        }

        attachedViews[tabId] = view
        if (view.session !== target) {
            if (view.session != null) view.releaseSession()
            view.setSession(target)
        }
        target.setActive(true)
        target.setFocused(true)
    }

    fun detach(tabId: String) {
        requireMainThread()
        val view = attachedViews.remove(tabId) ?: return
        if (view.session === sessions[tabId]) view.releaseSession()
        sessions[tabId]?.setFocused(false)
        sessions[tabId]?.setActive(false)
    }

    fun destroy() {
        requireMainThread()
        attachedViews.values.distinct().forEach { view -> if (view.session != null) runCatching { view.releaseSession() } }
        attachedViews.clear()
        sessions.values.forEach { session -> runCatching { session.close() } }
        sessions.clear()
    }

    private fun session(tabId: String): GeckoSession =
        sessions[tabId] ?: throw IllegalArgumentException("Unknown engine tab: $tabId")

    private fun requireMainThread() {
        check(Looper.myLooper() == Looper.getMainLooper()) { "Gecko engine adapter must be used from the Android main thread" }
    }

    private fun configure(tabId: String, session: GeckoSession) {
        session.setNavigationDelegate(object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                permissions: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean,
            ) {
                url?.let { sink.onEvent(EngineEvent.LocationChanged(tabId, it)) }
            }

            override fun onNewSession(parent: GeckoSession, uri: String): GeckoResult<GeckoSession> {
                val child = createTab(privateMode = parent.settings.usePrivateMode)
                val childSession = session(child.id)
                sink.onEvent(EngineEvent.NewTabCreated(child.id, uri))
                return GeckoResult.fromValue(childSession)
            }
        })
        session.setProgressDelegate(object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                sink.onEvent(EngineEvent.PageStarted(tabId, url))
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                sink.onEvent(EngineEvent.Progress(tabId, progress.coerceIn(0, 100)))
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                sink.onEvent(EngineEvent.PageStopped(tabId, success))
            }

            override fun onSessionStateChange(session: GeckoSession, state: GeckoSession.SessionState) {
                sink.onEvent(EngineEvent.SessionStateChanged(tabId, state.toString()))
            }

            override fun onSecurityChange(
                session: GeckoSession,
                securityInfo: GeckoSession.ProgressDelegate.SecurityInformation,
            ) {
                val mixed = securityInfo.mixedModeActive == GeckoSession.ProgressDelegate.SecurityInformation.CONTENT_LOADED ||
                    securityInfo.mixedModePassive == GeckoSession.ProgressDelegate.SecurityInformation.CONTENT_LOADED
                val level = when {
                    mixed -> SecurityLevel.MIXED_CONTENT
                    securityInfo.isSecure -> SecurityLevel.SECURE
                    securityInfo.host.isNullOrBlank() -> SecurityLevel.UNKNOWN
                    else -> SecurityLevel.INSECURE
                }
                val certificate = runCatching { securityInfo.certificate?.subjectX500Principal?.name }.getOrNull()
                sink.onEvent(EngineEvent.SecurityChanged(tabId, SecurityInfo(level, securityInfo.host, certificate)))
            }
        })
        session.setContentDelegate(object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                sink.onEvent(EngineEvent.TitleChanged(tabId, title))
            }

            override fun onCrash(session: GeckoSession) {
                sink.onEvent(EngineEvent.Crashed(tabId, "Gecko content process crashed"))
            }

            override fun onKill(session: GeckoSession) {
                sink.onEvent(EngineEvent.Crashed(tabId, "Gecko content process killed"))
            }
        })
    }
}
