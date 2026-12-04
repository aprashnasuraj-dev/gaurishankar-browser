package com.gaurishankar.pantheon

import android.os.Handler
import android.os.Looper
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher

/** Minimal Android main dispatcher, avoiding an additional kotlinx-coroutines-android dependency. */
object AndroidUiDispatcher : CoroutineDispatcher() {
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    override fun isDispatchNeeded(context: CoroutineContext): Boolean = Looper.myLooper() != Looper.getMainLooper()
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        if (!handler.post(block)) throw IllegalStateException("Main looper rejected HUD update")
    }
}
