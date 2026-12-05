package com.gaurishankar.pantheon.ui

import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.gaurishankar.pantheon.R
import com.gaurishankar.pantheon.shield.NotificationEvent
import com.gaurishankar.pantheon.shield.NotificationSeverity

/** Main-thread-owned bounded notifier. Timers are independent of animation completion. */
class FloatingNotifier(
    private val host: FrameLayout,
    private val onFailure: (Throwable) -> Unit
) {
    private val queue = HudNoticeQueue<NotificationEvent>(MAX_QUEUE) {
        when (it.severity) {
            NotificationSeverity.INFO -> 0
            NotificationSeverity.CAUTION -> 1
            NotificationSeverity.CRITICAL -> 2
        }
    }
    private var showing = false
    private var disposed = false
    private var generation = 0L
    private var hideTask: Runnable? = null
    private val view: View = LayoutInflater.from(host.context).inflate(R.layout.notifier_layout, host, false)
    private val title: TextView = view.findViewById(R.id.notifierTitle)
    private val message: TextView = view.findViewById(R.id.notifierMessage)

    init {
        requireMainThread()
        view.visibility = View.GONE
        host.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    fun enqueue(event: NotificationEvent) {
        requireMainThread()
        if (disposed) return
        queue.offer(event)
        showNext()
    }

    fun clear() {
        requireMainThread()
        generation++
        queue.clear()
        cancelDisplay()
    }

    fun dispose() {
        requireMainThread()
        if (disposed) return
        disposed = true
        clear()
        host.removeView(view)
    }

    fun queuedCount(): Int { requireMainThread(); return queue.size }
    fun overflowCount(): Long { requireMainThread(); return queue.overflowCount }

    private fun cancelDisplay() {
        hideTask?.let { view.removeCallbacks(it) }
        hideTask = null
        view.animate().cancel()
        view.visibility = View.GONE
        showing = false
    }

    private fun showNext() {
        if (disposed || showing) return
        while (!disposed && !showing) {
            val event = queue.poll() ?: return
            val ticket = ++generation
            showing = true
            val result = runCatching {
                title.text = event.title
                message.text = event.message
                title.setTextColor(when (event.severity) {
                    NotificationSeverity.INFO -> 0xFF167D3F.toInt()
                    NotificationSeverity.CAUTION -> 0xFF9A6700.toInt()
                    NotificationSeverity.CRITICAL -> 0xFFB42318.toInt()
                })
                view.visibility = View.VISIBLE
                view.alpha = 0f
                view.translationY = -80f
                view.animate().alpha(1f).translationY(0f).setDuration(220L).start()
                val task = Runnable {
                    if (!disposed && ticket == generation && showing) {
                        cancelDisplay()
                        showNext()
                    }
                }
                hideTask = task
                check(view.postDelayed(task, DISPLAY_MS)) { "Notifier timer rejected" }
            }
            if (result.isSuccess) return
            generation++
            cancelDisplay()
            onFailure(result.exceptionOrNull()!!)
        }
    }

    private fun requireMainThread() {
        check(Looper.myLooper() == Looper.getMainLooper()) { "HUD notifier requires main thread" }
    }

    private companion object {
        const val MAX_QUEUE = 10
        const val DISPLAY_MS = 3_200L
    }
}
