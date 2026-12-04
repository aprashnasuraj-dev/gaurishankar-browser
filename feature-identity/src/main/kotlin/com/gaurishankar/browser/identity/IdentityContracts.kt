package com.gaurishankar.browser.identity

data class SessionInventoryEntry(
    val origin: String,
    val lastVerifiedAtEpochMs: Long?,
    val reauthenticationSuggested: Boolean,
    val isolatedProfile: Boolean,
)

interface SessionInventoryRepository {
    fun list(): List<SessionInventoryEntry>
    fun update(entry: SessionInventoryEntry)
    fun remove(origin: String): Boolean
}

/** Credential material is intentionally absent from this API. Platform Credential Manager owns it. */
interface ReauthenticationCoordinator {
    fun requestReauthentication(origin: String): Boolean
}
