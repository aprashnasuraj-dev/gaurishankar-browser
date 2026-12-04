package com.gaurishankar.browser.kernel

import com.gaurishankar.browser.model.BrowserEvent
import com.gaurishankar.browser.model.BrowserState
import com.gaurishankar.browser.model.ClosedTab
import com.gaurishankar.browser.model.TabKind
import com.gaurishankar.browser.model.TabState

/** Pure state reducer. Engine callbacks are converted to BrowserEvent before reaching UI state. */
object BrowserReducer {
    fun select(state: BrowserState, id: String): BrowserState {
        val tab = state.orderedTabs.firstOrNull { it.id == id } ?: return state
        return if (tab.kind == TabKind.PRIVATE) {
            state.copy(selectedTabId = id, privateSelectedTabId = id)
        } else {
            state.copy(selectedTabId = id)
        }
    }

    fun add(state: BrowserState, tab: TabState, select: Boolean = true): BrowserState {
        if (state.orderedTabs.any { it.id == tab.id }) return state
        val tabs = state.orderedTabs + tab
        return if (select) select(state.copy(orderedTabs = tabs), tab.id) else state.copy(orderedTabs = tabs)
    }

    fun close(state: BrowserState, id: String, now: Long): BrowserState {
        val tab = state.orderedTabs.firstOrNull { it.id == id } ?: return state
        val index = state.orderedTabs.indexOfFirst { it.id == id }
        val remaining = state.orderedTabs.filterNot { it.id == id }
        val fallback = remaining.getOrNull(index.coerceAtMost(remaining.lastIndex))?.id
            ?: remaining.lastOrNull()?.id
        return state.copy(
            orderedTabs = remaining,
            selectedTabId = if (state.selectedTabId == id) fallback else state.selectedTabId,
            privateSelectedTabId = if (state.privateSelectedTabId == id) {
                remaining.lastOrNull { it.kind == TabKind.PRIVATE }?.id
            } else state.privateSelectedTabId,
            closedTabs = (listOf(ClosedTab(tab, now)) + state.closedTabs).take(MAX_CLOSED_TABS),
        )
    }

    fun undoClose(state: BrowserState): BrowserState {
        val closed = state.closedTabs.firstOrNull() ?: return state
        val restored = state.copy(
            orderedTabs = state.orderedTabs + closed.tab,
            closedTabs = state.closedTabs.drop(1),
        )
        return select(restored, closed.tab.id)
    }

    fun reorder(state: BrowserState, from: Int, to: Int): BrowserState {
        if (from !in state.orderedTabs.indices || to !in state.orderedTabs.indices) return state
        val copy = state.orderedTabs.toMutableList()
        val item = copy.removeAt(from)
        copy.add(to, item)
        return state.copy(orderedTabs = copy)
    }

    fun reduce(state: BrowserState, event: BrowserEvent): BrowserState {
        val id = when (event) {
            is BrowserEvent.PageStarted -> event.tabId
            is BrowserEvent.Progress -> event.tabId
            is BrowserEvent.LocationChanged -> event.tabId
            is BrowserEvent.TitleChanged -> event.tabId
            is BrowserEvent.SessionStateChanged -> event.tabId
            is BrowserEvent.PageStopped -> event.tabId
            is BrowserEvent.SecurityChanged -> event.tabId
        }
        if (state.orderedTabs.none { it.id == id }) return state
        val updated = state.orderedTabs.map { tab ->
            if (tab.id != id) tab else when (event) {
                is BrowserEvent.PageStarted -> tab.copy(url = event.url, loading = true, progress = 0)
                is BrowserEvent.Progress -> tab.copy(progress = event.value.coerceIn(0, 100), loading = event.value < 100)
                is BrowserEvent.LocationChanged -> tab.copy(url = event.url)
                is BrowserEvent.TitleChanged -> tab.copy(title = event.title.ifBlank { tab.title })
                is BrowserEvent.SessionStateChanged -> tab.copy(sessionStateRef = event.serializedRef)
                is BrowserEvent.PageStopped -> tab.copy(loading = false, progress = if (event.success) 100 else tab.progress)
                is BrowserEvent.SecurityChanged -> tab.copy(security = event.security)
            }
        }
        return state.copy(orderedTabs = updated)
    }

    private const val MAX_CLOSED_TABS = 20
}
