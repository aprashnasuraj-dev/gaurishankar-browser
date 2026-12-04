package com.gaurishankar.browser.model

/** Serializable browser-domain state. No Gecko or Android types cross this boundary. */
enum class LoadMode { FULL, BALANCED, LITE, TEXT }
enum class Initiator { USER_TYPED, LINK, HISTORY, RESTORE, EXTERNAL_INTENT, EXTENSION, RETRY }
enum class TabKind { NORMAL, PRIVATE }

data class TabState(
    val id: String,
    val url: String = "about:blank",
    val title: String = "New tab",
    val kind: TabKind = TabKind.NORMAL,
    val loading: Boolean = false,
    val progress: Int = 0,
    val mode: LoadMode = LoadMode.BALANCED,
    val spaceId: String? = null,
    val lastAccessedEpochMs: Long = 0L,
    val sessionStateRef: String? = null,
)

data class ClosedTab(val tab: TabState, val closedAtEpochMs: Long)
data class BrowserState(
    val orderedTabs: List<TabState> = emptyList(),
    val selectedTabId: String? = null,
    val closedTabs: List<ClosedTab> = emptyList(),
)

data class SitePolicy(
    val origin: String,
    val modeOverride: LoadMode? = null,
    val autoplayAllowed: Boolean = false,
    val trackerException: Boolean = false,
    val snapshotAllowed: Boolean = true,
    val permissions: Map<String, String> = emptyMap(),
)

data class HudState(
    val originRttMs: Long? = null,
    val serverWaitMs: Long? = null,
    val observedBytes: Long = 0L,
    val observedRateKbps: Long? = null,
    val cause: String = "unknown",
    val confidence: String = "low",
    val suggestedAction: String? = null,
)

data class EvidenceNote(
    val id: String,
    val quote: String,
    val sourceUrl: String,
    val capturedAtEpochMs: Long,
    val anchor: String? = null,
    val snapshotPath: String? = null,
)
