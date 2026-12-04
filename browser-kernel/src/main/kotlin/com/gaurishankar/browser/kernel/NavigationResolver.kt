package com.gaurishankar.browser.kernel

import java.net.IDN
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

sealed interface NavigationResolution {
    data class Web(val url: String) : NavigationResolution
    data class Search(val url: String, val query: String) : NavigationResolution
    data class External(val uri: String, val requiresConfirmation: Boolean = true) : NavigationResolution
    data class LocalContent(val uri: String, val requiresUserGrant: Boolean = true) : NavigationResolution
    data class Rejected(val reason: String) : NavigationResolution
}

/** HTTPS-first parser with explicit external/local-content boundaries and no Android dependency. */
object NavigationResolver {
    private val hostnameLike = Regex("^[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?(?::[0-9]{1,5})?(?:[/?:#].*)?$")
    private val webSchemes = setOf("http", "https")
    private val internalSchemes = setOf("about")
    private val localSchemes = setOf("file", "content")

    fun resolve(raw: String?, searchTemplate: String = "https://www.google.com/search?q=%s"): NavigationResolution {
        val input = raw.orEmpty().trim()
        if (input.isEmpty()) return NavigationResolution.Web("about:blank")
        if (input.any { it.code < 0x20 || it.code == 0x7f }) return NavigationResolution.Rejected("control character")

        val explicit = runCatching { URI(input) }.getOrNull()
        val scheme = explicit?.scheme?.lowercase(Locale.ROOT)
        if (scheme != null) {
            return when {
                scheme in webSchemes -> canonicalizeWeb(explicit)
                scheme in internalSchemes -> NavigationResolution.Web(input)
                scheme == "data" -> NavigationResolution.Web(input)
                scheme in localSchemes -> NavigationResolution.LocalContent(input)
                scheme == "javascript" -> NavigationResolution.Rejected("javascript navigation is not accepted from the address resolver")
                else -> NavigationResolution.External(input, requiresConfirmation = true)
            }
        }

        if (looksLikeHostname(input)) {
            val uri = runCatching { URI("https://$input") }.getOrNull()
                ?: return NavigationResolution.Rejected("invalid hostname")
            return canonicalizeWeb(uri)
        }

        val encoded = URLEncoder.encode(input, StandardCharsets.UTF_8)
        val template = searchTemplate.takeIf { it.contains("%s") } ?: "https://www.google.com/search?q=%s"
        return NavigationResolution.Search(String.format(Locale.ROOT, template, encoded), input)
    }

    private fun canonicalizeWeb(uri: URI): NavigationResolution {
        val scheme = uri.scheme.lowercase(Locale.ROOT)
        val host = uri.host
        if (host.isNullOrBlank()) return NavigationResolution.Rejected("web URL missing host")
        val asciiHost = runCatching { IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES) }.getOrNull()
            ?: return NavigationResolution.Rejected("invalid IDN host")
        val port = if (uri.port >= 0) ":${uri.port}" else ""
        val rawPath = uri.rawPath?.ifBlank { "/" } ?: "/"
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        val fragment = uri.rawFragment?.let { "#$it" }.orEmpty()
        return NavigationResolution.Web("$scheme://$asciiHost$port$rawPath$query$fragment")
    }

    private fun looksLikeHostname(input: String): Boolean {
        if (!hostnameLike.matches(input)) return false
        val host = input.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
        return host.contains('.') || host.equals("localhost", ignoreCase = true)
    }
}
