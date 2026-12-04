package com.gaurishankar.pantheon

import java.util.ArrayDeque
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession

/** Process-memory session owner. The root session survives Activity recreation. */
object BrowserSessionHolder {
    private var root: GeckoSession? = null
    private var initialLoadPending = false
    private val stack = ArrayDeque<GeckoSession>()

    @Synchronized
    fun root(runtime: GeckoRuntime): GeckoSession {
        val existing = root
        if (existing != null) {
            if (stack.isEmpty()) stack.addLast(existing)
            return existing
        }
        return GeckoSession().also { created ->
            created.open(runtime)
            root = created
            initialLoadPending = true
            stack.clear()
            stack.addLast(created)
        }
    }

    @Synchronized
    fun consumeInitialLoad(): Boolean {
        val result = initialLoadPending
        initialLoadPending = false
        return result
    }

    /** Gecko opens child sessions returned by NavigationDelegate.onNewSession. */
    @Synchronized
    fun newChild(@Suppress("UNUSED_PARAMETER") runtime: GeckoRuntime): GeckoSession {
        val child = GeckoSession()
        stack.addLast(child)
        return child
    }

    @Synchronized
    fun current(runtime: GeckoRuntime): GeckoSession = stack.peekLast() ?: root(runtime)

    @Synchronized
    fun previousAfterClosingCurrent(): GeckoSession? {
        if (stack.size <= 1) return null
        val current = stack.removeLast()
        runCatching { current.close() }
        return stack.peekLast()
    }

    @Synchronized
    fun close(session: GeckoSession): GeckoSession? {
        if (session === root) return null
        stack.remove(session)
        runCatching { session.close() }
        return stack.peekLast() ?: root
    }

    @Synchronized
    fun snapshot(): List<GeckoSession> = stack.toList()

    @Synchronized
    fun resetAfterFailure() {
        stack.forEach { session -> runCatching { session.close() } }
        stack.clear()
        root = null
        initialLoadPending = false
    }
}
