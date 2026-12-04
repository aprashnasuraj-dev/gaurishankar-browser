package com.gaurishankar.browser.model

/** Serializable browser-domain state. No Gecko or Android framework types cross this boundary. */
enum class LoadMode { FULL, BALANCED, LITE, TEXT }
enum class Initiator { USER_TYPED, LINK, HISTORY, RESTORE, EXTERNAL_INTENT, EXTENSION, RETRY }
enum class TabKind { NORMAL, PRIVATE }
enum class AutoplayPolicy { ALLOW, BLOCK, ASK }
enum class SnapshotPolicy { ALLOW, DENY, ASK }
enum class PermissionDecision { ALLOW, DENY, ASK }
enum class SecurityLevel { UNKNOWN, INSECURE, SECURE, MIXED_CONTENT }
enum class LoadStage { IDLE, DNS_OR_CONNECT, SERVER_WAIT, TRANSFER, RENDER, COMPLETE, FAILED }
enum class SlowCause { NETWORK, SERVER, PAGE_OR_DEVICE, UNKNOWN }
enum class Confidence { LOW, MEDIUM, HIGH }
enum class HudAction { RETRY, SWITCH_LITE, SWITCH_TEXT, RUN_ACTIVE_TEST, NONE }
enum class AnchorStatus { QUOTE_RESOLVED, FRAGMENT_RESOLVED, SELECTOR_RESOLVED, UNRESOLVED }
enum class DownloadDangerState { SAFE, UNKNOWN, MIME_MISMATCH, BLOCKED }

data class SecurityInfo(
    val level: SecurityLevel = SecurityLevel.UNKNOWN,
    val host: String? = null,
    val certificateSummary: String? = null,
)

data class TabState(
    val id: String,
    val url: String = "about:blank",
    val title: String = "New tab",
    val kind: TabKind = TabKind.NORMAL,
    val loading: Boolean = false,
    val progress: Int = 0,
    val security: SecurityInfo? = null,
    val mode: LoadMode = LoadMode.BALANCED,
    val spaceId: String? = null,
    val lastAccessedEpochMs: Long = 0L,
    val sessionStateRef: String? = null,
) {
    init {
        require(id.isNotBlank())
        require(progress in 0..100)
    }
}

data class ClosedTab(val tab: TabState, val closedAtEpochMs: Long)

data class BrowserState(
    val orderedTabs: List<TabState> = emptyList(),
    val selectedTabId: String? = null,
    val privateSelectedTabId: String? = null,
    val closedTabs: List<ClosedTab> = emptyList(),
    val appMode: LoadMode = LoadMode.BALANCED,
)

data class SitePolicy(
    val origin: String,
    val modeOverride: LoadMode? = null,
    val autoplayPolicy: AutoplayPolicy = AutoplayPolicy.BLOCK,
    val trackerException: Boolean = false,
    val snapshotPolicy: SnapshotPolicy = SnapshotPolicy.ALLOW,
    val permissionDecisions: Map<String, PermissionDecision> = emptyMap(),
) {
    init { require(origin.isNotBlank()) }
}

data class HudState(
    val stage: LoadStage = LoadStage.IDLE,
    val observedBytes: Long? = null,
    val observedRateKbps: Long? = null,
    val originRttMs: Long? = null,
    val serverWaitMs: Long? = null,
    val linkEstimateKbps: Int? = null,
    val cause: SlowCause = SlowCause.UNKNOWN,
    val confidence: Confidence = Confidence.LOW,
    val suggestedAction: HudAction = HudAction.NONE,
)

data class EvidenceNote(
    val id: String,
    val canonicalUrl: String,
    val pageTitle: String? = null,
    val accessedAtEpochMs: Long,
    val exactQuote: String? = null,
    val prefix: String? = null,
    val suffix: String? = null,
    val textFragment: String? = null,
    val selector: String? = null,
    val body: String,
    val tags: Set<String> = emptySet(),
    val snapshotId: String? = null,
    val voiceTranscript: String? = null,
    val anchorStatus: AnchorStatus = AnchorStatus.UNRESOLVED,
    val spaceId: String? = null,
    val schemaVersion: Int = 1,
) {
    init {
        require(id.isNotBlank())
        require(canonicalUrl.isNotBlank())
        require(schemaVersion > 0)
    }
}

data class Bookmark(
    val id: String,
    val url: String,
    val title: String,
    val folder: String? = null,
    val spaceId: String? = null,
    val evidenceNoteId: String? = null,
    val createdAtEpochMs: Long,
)

data class DownloadRecord(
    val id: String,
    val url: String,
    val mimeType: String? = null,
    val expectedBytes: Long? = null,
    val receivedBytes: Long = 0L,
    val resumable: Boolean = false,
    val destinationUri: String? = null,
    val dangerState: DownloadDangerState = DownloadDangerState.UNKNOWN,
    val meteredAllowed: Boolean = true,
) {
    init {
        require(receivedBytes >= 0)
        require(expectedBytes == null || expectedBytes >= 0)
    }
}

data class FormFillTemplate(
    val id: String,
    val label: String,
    val fields: Map<String, String>,
    val updatedAtEpochMs: Long,
)

data class ClipboardEntry(
    val id: String,
    val contentType: String,
    val value: String,
    val copiedAtEpochMs: Long,
    val sensitive: Boolean,
)

sealed interface BrowserEvent {
    data class PageStarted(val tabId: String, val url: String) : BrowserEvent
    data class Progress(val tabId: String, val value: Int) : BrowserEvent
    data class LocationChanged(val tabId: String, val url: String) : BrowserEvent
    data class TitleChanged(val tabId: String, val title: String) : BrowserEvent
    data class SessionStateChanged(val tabId: String, val serializedRef: String) : BrowserEvent
    data class PageStopped(val tabId: String, val success: Boolean) : BrowserEvent
    data class SecurityChanged(val tabId: String, val security: SecurityInfo?) : BrowserEvent
}
