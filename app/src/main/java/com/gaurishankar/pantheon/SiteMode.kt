package com.gaurishankar.pantheon

import android.content.Context

/** Global browsing preference, applied before first load and carried into the fallback engine. */
internal object SiteMode {
    private const val PREFS = "browser_preferences"
    private const val KEY = "desktop_site"
    fun read(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
    fun write(context: Context, desktop: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, desktop).apply()
    }

    fun desktopUserAgent(mobile: String): String {
        // Preserve the actual installed Chromium version, not a fabricated or stale version.
        val chrome = Regex("Chrome/[0-9.]+").find(mobile)?.value ?: return mobile
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) $chrome Safari/537.36"
    }
}
