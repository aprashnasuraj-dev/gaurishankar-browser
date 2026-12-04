package com.gaurishankar.browser.bookmarks

import com.gaurishankar.browser.model.Bookmark

interface BookmarkRepository {
    fun get(id: String): Bookmark?
    fun list(spaceId: String? = null): List<Bookmark>
    fun put(bookmark: Bookmark)
    fun delete(id: String): Boolean
}

data class BookmarkHealth(
    val bookmarkId: String,
    val lastCheckedAtEpochMs: Long,
    val reachable: Boolean,
    val contentChanged: Boolean,
)
