package com.gaurishankar.browser.kernel

import com.gaurishankar.browser.model.Initiator
import com.gaurishankar.browser.model.SecurityInfo

/** Engine-neutral request boundary. Concrete Gecko types stay in engine-gecko. */
data class BrowserRequest(
    val url: String,
    val initiator: Initiator,
    val referrerUrl: String? = null,
)

data class EngineTab(val id: String, val privateMode: Boolean)

sealed interface EngineEvent {
    data class PageStarted(val tabId: String, val url: String) : EngineEvent
    data class Progress(val tabId: String, val progress: Int) : EngineEvent
    data class LocationChanged(val tabId: String, val url: String) : EngineEvent
    data class TitleChanged(val tabId: String, val title: String?) : EngineEvent
    data class SecurityChanged(val tabId: String, val security: SecurityInfo?) : EngineEvent
    data class SessionStateChanged(val tabId: String, val serializedState: String) : EngineEvent
    data class NewTabCreated(val tabId: String, val initialUrl: String) : EngineEvent
    data class PageStopped(val tabId: String, val success: Boolean) : EngineEvent
    data class Crashed(val tabId: String, val message: String) : EngineEvent
}

fun interface EngineEventSink {
    fun onEvent(event: EngineEvent)
}

interface BrowserEngine {
    fun createTab(privateMode: Boolean): EngineTab
    fun load(tabId: String, request: BrowserRequest)
    fun setActive(tabId: String, active: Boolean)
    fun setFocused(tabId: String, focused: Boolean)
    /** Restore an opaque engine state previously emitted through EngineEvent.SessionStateChanged. */
    fun restoreState(tabId: String, serializedState: String): Boolean
    fun close(tabId: String)
}

interface SessionStateRepository {
    fun save(tabId: String, serializedState: String): String
    fun load(ref: String): String?
    fun delete(ref: String): Boolean
}
