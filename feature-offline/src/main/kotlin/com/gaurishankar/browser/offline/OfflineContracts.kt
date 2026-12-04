package com.gaurishankar.browser.offline

data class SnapshotDescriptor(
    val id: String,
    val originalUrl: String,
    val savedAtEpochMs: Long,
    val contentRef: String,
    val pinned: Boolean,
    val sensitiveOrigin: Boolean,
)

interface SnapshotRepository {
    fun get(id: String): SnapshotDescriptor?
    fun list(): List<SnapshotDescriptor>
    fun put(snapshot: SnapshotDescriptor)
    fun delete(id: String): Boolean
}

object SnapshotEvictionPolicy {
    fun evictionOrder(items: List<SnapshotDescriptor>): List<SnapshotDescriptor> =
        items.filterNot { it.pinned }.sortedBy { it.savedAtEpochMs }
}
