package com.gaurishankar.pantheon

import android.view.MotionEvent

/** Browser-engine contract intentionally free of GeckoView types. */
interface BrowserEngine {
    val ring: ShieldRing
    fun start(initialUrl: String): Result<Unit>
    fun navigate(url: String)
    fun goBack(): Boolean
    fun goForward(): Boolean
    fun reload()
    fun setDesktopMode(enabled: Boolean, reloadPage: Boolean = false)
    fun onTouchEvent(event: MotionEvent) = Unit
    fun destroy()
}

interface BrowserEngineHost {
    fun onEngineLocation(url: String)
    fun onEngineProgress(progress: Int, visible: Boolean)
    fun onEngineFinding(message: String)
    fun onPageLoadFailed() = Unit
    fun onPrimeFailure(error: Throwable)
}
