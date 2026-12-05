package com.gaurishankar.pantheon.ui

import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.gaurishankar.pantheon.R
import com.gaurishankar.pantheon.shield.NotificationEvent
import com.gaurishankar.pantheon.shield.NotificationSeverity
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/** Bounded in-app notifier. It never blocks touches or browser navigation. */
class FloatingNotifier(
    private val host: FrameLayout,
    private val onFailure: (Throwable) -> Unit
) {
    private val queue = ConcurrentLinkedQueue<NotificationEvent>()
    private val showing = AtomicBoolean(false)
    private var disposed = false
    private val hideTask = Runnable { if (!disposed) hideCurrent() }
    private val view: View = LayoutInflater.from(host.context).inflate(R.layout.notifier_layout, host, false)
    private val title: TextView = view.findViewById(R.id.notifierTitle)
    private val message: TextView = view.findViewById(R.id.notifierMessage)

    init {
        host.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    fun enqueue(event: NotificationEvent) {
        if (disposed) return
        while (queue.size >= MAX_QUEUE) queue.poll()
        queue.offer(event)
        showNext()
    }

    fun clear() { queue.clear(); view.removeCallbacks(hideTask); view.animate().cancel(); view.visibility = View.GONE; showing.set(false) }
    fun dispose() { disposed = true; clear(); host.removeView(view) }
    fun queuedCount(): Int = queue.size

    private fun showNext() {
        if (disposed || !showing.compareAndSet(false, true)) return
        val event = queue.poll() ?: run { showing.set(false); return }
        runCatching {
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
            view.animate().alpha(1f).translationY(0f).setDuration(220L).withEndAction {
                if (!disposed) view.postDelayed(hideTask, DISPLAY_MS)
            }.start()
        }.onFailure { error -> showing.set(false); view.visibility = View.GONE; onFailure(error) }
    }

    private fun hideCurrent() {
        runCatching {
            view.animate().alpha(0f).translationY(-80f).setDuration(180L).withEndAction {
                view.visibility = View.GONE
                showing.set(false)
                showNext()
            }.start()
        }.onFailure { error -> showing.set(false); view.visibility = View.GONE; onFailure(error) }
    }

    private companion object {
        const val MAX_QUEUE = 10
        const val DISPLAY_MS = 3_200L
    }
}
