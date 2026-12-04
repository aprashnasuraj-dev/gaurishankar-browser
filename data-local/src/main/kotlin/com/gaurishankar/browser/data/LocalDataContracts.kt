package com.gaurishankar.browser.data

/**
 * Storage boundary only. Android Room/File implementations belong in an
 * Android-specific adapter; GeckoSession or other engine objects must never be
 * persisted here.
 */
interface TransactionalStore<T> {
    fun get(id: String): T?
    fun list(): List<T>
    fun put(id: String, value: T)
    fun delete(id: String): Boolean
    fun <R> transaction(block: TransactionalStore<T>.() -> R): R
}

data class MigrationStep(
    val fromVersion: Int,
    val toVersion: Int,
    val description: String,
) {
    init {
        require(fromVersion >= 0)
        require(toVersion == fromVersion + 1) { "Migrations must advance exactly one schema version" }
        require(description.isNotBlank())
    }
}

data class StoredAssetRef(
    val id: String,
    val relativePath: String,
    val sha256: String,
    val bytes: Long,
    val encrypted: Boolean,
) {
    init {
        require(id.isNotBlank())
        require(!relativePath.startsWith("/")) { "Asset paths must stay inside the app-owned store" }
        require(sha256.matches(Regex("[0-9a-fA-F]{64}")))
        require(bytes >= 0)
    }
}

interface AtomicAssetStore {
    /** Implementations must use temp-write -> fsync -> verify/encrypt -> atomic rename. */
    fun writeAtomic(id: String, content: ByteArray, sensitive: Boolean): StoredAssetRef
    fun read(ref: StoredAssetRef): ByteArray
    fun delete(ref: StoredAssetRef): Boolean
}
