package com.gaurishankar.pantheon

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

data class JourneyObservation(val journeyId: String, val changed: Boolean)

class JourneyCoordinator {
    private var activeJourneyId: String = newAnonymousJourney()
    private var activeTopLevelOrigin: String = ""

    @Synchronized
    fun currentJourneyId(): String = activeJourneyId

    @Synchronized
    fun observeUrl(url: String?, topLevelNavigation: Boolean = false): JourneyObservation {
        val before = activeJourneyId
        if (url.isNullOrBlank()) return JourneyObservation(before, false)
        val lowered = url.lowercase()
        if (lowered.contains("/logout") || lowered.contains("/signout") || lowered.contains("action=logout")) {
            activeJourneyId = newAnonymousJourney()
            if (topLevelNavigation) activeTopLevelOrigin = originOf(url)
            return JourneyObservation(activeJourneyId, true)
        }
        val ssoKey = extractParameter(url, "ssoKey")
        if (!ssoKey.isNullOrBlank()) {
            activeJourneyId = "sso-" + sha256Hex(ssoKey).take(24)
        } else if (topLevelNavigation) {
            val nextOrigin = originOf(url)
            if (activeTopLevelOrigin.isNotBlank() && nextOrigin.isNotBlank() && nextOrigin != activeTopLevelOrigin) {
                activeJourneyId = newAnonymousJourney()
            }
            if (nextOrigin.isNotBlank()) activeTopLevelOrigin = nextOrigin
        }
        return JourneyObservation(activeJourneyId, activeJourneyId != before)
    }


    private fun originOf(url: String): String = runCatching {
        val uri = URI(url)
        when {
            !uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank() -> {
                val port = if (uri.port >= 0) ":${uri.port}" else ""
                "${uri.scheme.lowercase()}://${uri.host.lowercase()}$port"
            }
            !uri.scheme.isNullOrBlank() -> "${uri.scheme.lowercase()}:"
            else -> ""
        }
    }.getOrDefault("")

    private fun extractParameter(url: String, target: String): String? {
        val rawQuery = runCatching { URI(url).rawQuery }.getOrNull()
            ?: url.substringAfter('?', "").substringBefore('#')
        if (rawQuery.isBlank()) return null
        return rawQuery.split('&').asSequence().mapNotNull { part ->
            val key = part.substringBefore('=', "")
            val value = part.substringAfter('=', "")
            if (key.equals(target, ignoreCase = true)) {
                runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value)
            } else null
        }.firstOrNull()
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun newAnonymousJourney(): String = "anonymous-" + UUID.randomUUID().toString()
}
