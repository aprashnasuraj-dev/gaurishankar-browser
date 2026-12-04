package com.gaurishankar.pantheon.shield

import java.net.URI
import java.security.MessageDigest
import java.util.LinkedHashMap

/** Provider fingerprinting from bounded URL structure; no provider-specific selector table. */
class Indra(private val capacity: Int = 16) {
    private val identities = object : LinkedHashMap<String, ProviderIdentity>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ProviderIdentity>?): Boolean = size > capacity
    }
    private var currentTag = "local"

    fun observe(url: String, journeyId: String): IndraFinding {
        val bounded = url.take(MAX_URL)
        val uri = runCatching { URI(bounded) }.getOrNull()
        val host = uri?.host?.lowercase().orEmpty().take(128)
        val pathToken = uri?.path.orEmpty().split('/').firstOrNull { it.isNotBlank() }.orEmpty().lowercase().take(48)
        val queryKeys = uri?.rawQuery.orEmpty().split('&').asSequence()
            .map { it.substringBefore('=').lowercase().take(32) }
            .filter { it.isNotBlank() }
            .distinct().sorted().take(12).toList()
        val family = when {
            host.isBlank() -> "LOCAL"
            pathToken.contains("api") || queryKeys.any { it.contains("api") } -> "API"
            pathToken.contains("game") || pathToken.contains("play") -> "GAME"
            pathToken.contains("cdn") || host.startsWith("cdn.") -> "CDN"
            else -> "PORTAL"
        }
        val material = "$host|$pathToken|${queryKeys.joinToString(",")}|$family"
        val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val tag = if (host.isBlank()) "local" else "${host.take(24)}-${digest.take(8)}"
        val identity = ProviderIdentity(
            tag = tag,
            host = host,
            family = family,
            confidence = if (host.isBlank()) 0.55f else 0.92f,
            journeyId = journeyId
        )
        identities[tag] = identity
        val changed = tag != currentTag
        currentTag = tag
        return IndraFinding(identity, changed, identity.confidence)
    }

    fun current(): ProviderIdentity = identities[currentTag] ?: ProviderIdentity(tag = currentTag)
    fun reset() { identities.clear(); currentTag = "local" }

    private companion object { const val MAX_URL = 4096 }
}
