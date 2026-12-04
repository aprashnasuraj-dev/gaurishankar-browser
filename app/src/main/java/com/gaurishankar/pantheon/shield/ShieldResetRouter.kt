package com.gaurishankar.pantheon.shield

import com.gaurishankar.pantheon.ShieldRouter
import java.lang.ref.WeakReference

/** Router-bound port for analysis reset. It never exposes or touches a browser runtime/session. */
class ShieldResetRouter(router: ShieldRouter, private val resetAction: (String) -> Unit) {
    private val routerRef = WeakReference(router)
    fun requestAnalysisReset(reason: String) {
        if (routerRef.get() != null) resetAction(reason.take(180))
    }
}
