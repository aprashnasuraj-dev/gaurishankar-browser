package com.gaurishankar.browser.spaces

import com.gaurishankar.browser.model.TabState

data class TaskSpace(val id: String, val title: String, val createdAtEpochMs: Long)

object HibernationPolicy {
    fun candidates(tabs: List<TabState>, selectedTabId: String?, limit: Int): List<TabState> =
        tabs.asSequence()
            .filter { it.id != selectedTabId && !it.loading }
            .sortedBy { it.lastAccessedEpochMs }
            .take(limit.coerceAtLeast(0))
            .toList()
}
