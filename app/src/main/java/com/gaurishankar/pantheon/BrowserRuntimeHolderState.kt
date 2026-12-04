package com.gaurishankar.pantheon

/** Gecko-free diagnostics bridge; Prime may update this through reflection-safe text only. */
object BrowserRuntimeHolderState {
    @Volatile private var value: String = "not-started"
    fun update(summary: String) { value = summary.take(240) }
    fun summary(): String = value
}
