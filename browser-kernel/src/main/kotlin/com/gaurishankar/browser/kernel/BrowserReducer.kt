package com.gaurishankar.browser.kernel

import com.gaurishankar.browser.model.BrowserState
import com.gaurishankar.browser.model.ClosedTab
import com.gaurishankar.browser.model.TabState

/** Pure tab reducer used by the UI and persistence adapters. */
object BrowserReducer {
    fun select(state: BrowserState, id: String): BrowserState =
        if (state.orderedTabs.any { it.id == id }) state.copy(selectedTabId = id) else state

    fun close(state: BrowserState, id: String, now: Long): BrowserState {
        val tab = state.orderedTabs.firstOrNull { it.id == id } ?: return state
        val remaining = state.orderedTabs.filterNot { it.id == id }
        val fallback = remaining.lastOrNull()?.id
        return state.copy(
            orderedTabs = remaining,
            selectedTabId = if (state.selectedTabId == id) fallback else state.selectedTabId,
            closedTabs = (listOf(ClosedTab(tab, now)) + state.closedTabs).take(20),
        )
    }

    fun undoClose(state: BrowserState): BrowserState {
        val closed = state.closedTabs.firstOrNull() ?: return state
        return state.copy(orderedTabs = state.orderedTabs + closed.tab, selectedTabId = closed.tab.id, closedTabs = state.closedTabs.drop(1))
    }

    fun reorder(state: BrowserState, from: Int, to: Int): BrowserState {
        if (from !in state.orderedTabs.indices || to !in state.orderedTabs.indices) return state
        val copy = state.orderedTabs.toMutableList(); val item = copy.removeAt(from); copy.add(to, item)
        return state.copy(orderedTabs = copy)
    }
}
