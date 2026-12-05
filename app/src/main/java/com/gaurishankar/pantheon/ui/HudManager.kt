package com.gaurishankar.pantheon.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.Button
import android.widget.TextView
import android.widget.Switch
import com.gaurishankar.pantheon.AndroidUiDispatcher
import com.gaurishankar.pantheon.CaptureStatus
import com.gaurishankar.pantheon.DiagnosticsActivity
import com.gaurishankar.pantheon.HudStudioActivity
import com.gaurishankar.pantheon.ModuleHealth
import com.gaurishankar.pantheon.OverallVerdict
import com.gaurishankar.pantheon.PageCoverage
import com.gaurishankar.pantheon.R
import com.gaurishankar.pantheon.ShieldCoordinator
import com.gaurishankar.pantheon.ShieldDispatchers
import com.gaurishankar.pantheon.ShieldSystemSnapshot
import com.gaurishankar.pantheon.proofshield.ShieldId
import com.gaurishankar.pantheon.shield.BonusObservationHub
import com.gaurishankar.pantheon.shield.PantheonHealth
import com.gaurishankar.pantheon.shield.Parvati
import com.gaurishankar.pantheon.shield.ShieldStateSnapshot
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Persistent movable Shield trust console.
 *
 * The HUD is driven by the root ShieldStateStore, then takes one atomic-style projection of every
 * dependent subsystem for the same render pass. It never promotes engine readiness into analytical
 * readiness and persists its mode and relative screen position.
 */
class HudManager(
    private val activity: Activity,
    private val host: FrameLayout,
    private val coordinator: ShieldCoordinator,
    private val errorSink: (String, Throwable) -> Unit = coordinator::recordUiFailure
) {
    private enum class Mode { BUBBLE, COMPACT, EXPANDED }

    private val enabled = AtomicBoolean(true)
    private val hud: View = LayoutInflater.from(host.context).inflate(R.layout.hud_overlay, host, false)
    private val title: TextView = hud.findViewById(R.id.pantheonHudTitle)
    private val dimensions: TextView = hud.findViewById(R.id.pantheonHudConfidence)
    private val expanded: View = hud.findViewById(R.id.pantheonHudExpanded)
    private val cores: TextView = hud.findViewById(R.id.pantheonHudCores)
    private val metrics: TextView = hud.findViewById(R.id.pantheonHudMetrics)
    private val detail: TextView = hud.findViewById(R.id.pantheonHudDetail)
    private val actionStatus: TextView = hud.findViewById(R.id.hudActionStatus)
    private val notifier = FloatingNotifier(host) { reportFailure("notifier", it) }
    private var renderFailed = false
    private var mbteStatus = ""
    private val boundsListener = View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
            applyMode()
            hud.post { if (enabled.get()) restorePosition() }
        }
    }
    private val prefs = host.context.getSharedPreferences(PREFS, 0)
    private var job: Job? = null
    private var uiScope = CoroutineScope(SupervisorJob() + AndroidUiDispatcher)
    private var mode = runCatching { Mode.valueOf(prefs.getString(KEY_MODE, Mode.COMPACT.name) ?: Mode.COMPACT.name) }
        .getOrDefault(Mode.COMPACT)
    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0f
    private var startY = 0f
    private var dragged = false
    private val touchSlop = ViewConfiguration.get(host.context).scaledTouchSlop

    init {
        host.addView(hud, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = android.view.Gravity.BOTTOM or android.view.Gravity.END
        })
        installHeaderInteraction()
        installActionControls()
        host.addOnLayoutChangeListener(boundsListener)
        hud.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) restorePosition()
        }
        applyMode()
        host.post { if (enabled.get()) restorePosition() }
    }

    fun start() {
        job?.cancel()
        uiScope.cancel()
        uiScope = CoroutineScope(SupervisorJob() + AndroidUiDispatcher)
        job = uiScope.launch {
            // Render immediately, then refresh independent subsystem state and freshness at 1 Hz.
            while (isActive && enabled.get()) {
                renderSafely()
                runCatching {
                    repeat(MAX_DRAIN_PER_TICK) { Parvati.pollNotification()?.let(notifier::enqueue) }
                }.onFailure { reportFailure("notifier", it) }
                delay(1_000L)
            }
        }
    }

    fun stop() {
        enabled.set(false)
        BonusObservationHub.configure(false)
        host.removeOnLayoutChangeListener(boundsListener)
        job?.cancel()
        job = null
        uiScope.cancel()
        notifier.dispose()
        host.removeView(hud)
    }

    fun showExpanded() {
        if (!enabled.get()) return
        hud.visibility = View.VISIBLE
        mode = Mode.EXPANDED
        prefs.edit().putString(KEY_MODE, mode.name).apply()
        applyMode()
        renderSafely()
    }

    private fun installActionControls() {
        val liveCapture = hud.findViewById<Switch>(R.id.hudLiveCapture)
        val bonusTriggers = hud.findViewById<Switch>(R.id.hudBonusTriggers)
        val provider = hud.findViewById<Button>(R.id.hudProvider)
        val mbte = hud.findViewById<Button>(R.id.hudMbte)
        val studio = hud.findViewById<Button>(R.id.hudStudio)
        val diagnostics = hud.findViewById<Button>(R.id.hudDiagnostics)
        val minimize = hud.findViewById<Button>(R.id.pantheonHudMinimize)
        val close = hud.findViewById<Button>(R.id.pantheonHudClose)

        val captureEnabled = prefs.getBoolean(KEY_CAPTURE_ENABLED, true)
        coordinator.setCaptureUserEnabled(captureEnabled)
        liveCapture.isChecked = captureEnabled
        liveCapture.setOnCheckedChangeListener { _, checked ->
            if (!enabled.get()) return@setOnCheckedChangeListener
            coordinator.setCaptureUserEnabled(checked)
            prefs.edit().putBoolean(KEY_CAPTURE_ENABLED, checked).apply()
            renderSafely()
        }

        val bonusEnabled = prefs.getBoolean(KEY_BONUS_ENABLED, false)
        BonusObservationHub.configure(bonusEnabled)
        bonusTriggers.isChecked = bonusEnabled
        bonusTriggers.setOnCheckedChangeListener { _, checked ->
            if (!enabled.get()) return@setOnCheckedChangeListener
            BonusObservationHub.configure(checked)
            prefs.edit().putBoolean(KEY_BONUS_ENABLED, checked).apply()
            renderSafely()
        }

        provider.setOnClickListener { showProvider() }
        diagnostics.setOnClickListener {
            runCatching {
                activity.startActivity(Intent(activity, DiagnosticsActivity::class.java).apply {
                    putExtra(DiagnosticsActivity.EXTRA_DIAGNOSTICS, studioSnapshot())
                })
            }.onFailure {
                mbteStatus = "Diagnostics failed: ${it.javaClass.simpleName}"
                reportFailure("diagnostics", it)
                renderSafely()
            }
        }
        studio.setOnClickListener {
            runCatching {
                activity.startActivity(Intent(activity, HudStudioActivity::class.java).apply {
                    putExtra(HudStudioActivity.EXTRA_SNAPSHOT, studioSnapshot())
                })
            }.onFailure {
                mbteStatus = "Studio failed: ${it.javaClass.simpleName}"
                reportFailure("studio", it)
                renderSafely()
            }
        }
        mbte.setOnClickListener {
            if (!mbte.isEnabled || !enabled.get()) return@setOnClickListener
            mbte.isEnabled = false
            mbte.text = "MBTE RUNNING"
            mbteStatus = "MBTE running local model transitions…"
            renderSafely()
            ShieldDispatchers.analysisScope.launch {
                val report = runCatching { HudMbteEngine.run() }
                activity.runOnUiThread {
                    if (!enabled.get() || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    mbte.isEnabled = true
                    mbte.text = "START MBTE"
                    report.onSuccess { result ->
                        mbteStatus = result.summary() + " · " + String.format(Locale.US, "%.1f ms", result.durationNanos / 1_000_000.0)
                    }.onFailure { error ->
                        mbteStatus = "MBTE FAILED · ${error.javaClass.simpleName}"
                        reportFailure("mbte", error)
                    }
                    renderSafely()
                }
            }
        }
        minimize.setOnClickListener {
            mode = Mode.COMPACT
            prefs.edit().putString(KEY_MODE, mode.name).apply()
            applyMode()
        }
        close.setOnClickListener {
            mode = Mode.BUBBLE
            prefs.edit().putString(KEY_MODE, mode.name).apply()
            applyMode()
        }
    }

    private fun showProvider() {
        val root = coordinator.systemSnapshot().root
        val message = buildString {
            appendLine("Identity: ${root.providerIdentity}")
            appendLine("Host: ${root.providerHost.ifBlank { "unknown" }}")
            appendLine("Adapter: ${root.providerAdapterStatus}")
            appendLine("Confidence: " + String.format(Locale.US, "%.0f%%", root.providerAdapterConfidence * 100f))
            appendLine("Mapped fields: ${root.providerMappedFields}")
            appendLine("Schema paths: ${root.providerSchemaPaths}")
            appendLine("Validation gates: ${if (root.providerValidationGatesPassed) "passed" else "pending"}")
            append("Financial interpretation: ${if (root.providerFinancialAnalysisSuspended) "suspended" else "enabled"}")
        }
        AlertDialog.Builder(activity)
            .setTitle("Provider")
            .setMessage(message)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun studioSnapshot(): String {
        val system = coordinator.systemSnapshot()
        val root = system.root
        val bonus = BonusObservationHub.snapshot()
        val origin = runCatching {
            val uri = URI(root.activeUrl)
            val scheme = uri.scheme.orEmpty()
            val host = uri.host.orEmpty()
            if (scheme.isBlank() || host.isBlank()) "unavailable" else "$scheme://$host"
        }.getOrDefault("unavailable")
        return buildString {
            appendLine("=== Pantheon Studio snapshot ===")
            appendLine("Origin=$origin")
            appendLine("Engine=${root.engineHealth}; ring=${root.ring}; capture=${root.captureStatus}; coverage=${root.pageCoverage}")
            appendLine("Proof=${root.proofGrade}; verdict=${root.verdict}; evidence=${system.evidenceBus.accepted}")
            appendLine("Rounds=${root.completeRounds}; partial=${root.partialRounds}; balance=${root.balanceUpdates}")
            appendLine("Provider=${root.providerIdentity}; adapter=${root.providerAdapterStatus}; confidence=${root.providerAdapterConfidence}")
            appendLine("Bonus enabled=${bonus.enabled}; active=${bonus.active}; triggers=${bonus.triggerCount}; source=${bonus.lastSource}")
            appendLine("Ingress criticalRejected=${system.ingress.criticalRejected}; normalRejected=${system.ingress.normalRejected}; telemetryShed=${system.ingress.telemetryShed}")
            appendLine("Snapshot consistent=${system.consistent}; revision=${system.revision}")
        }
    }

    private fun renderSafely() {
        runCatching { render(coordinator.systemSnapshot(), Parvati.state.value) }
            .onSuccess { renderFailed = false }
            .onFailure { error ->
                if (!renderFailed) reportFailure("hud", error)
                renderFailed = true
                title.text = "Pantheon · HUD limited"
                dimensions.text = "Status temporarily unavailable; retrying."
                cores.text = ""
                metrics.text = ""
                detail.text = "No current assessment available."
            }
    }

    private fun render(system: ShieldSystemSnapshot, pantheon: ShieldStateSnapshot) {
        val root = system.root
        val bus = system.evidenceBus
        val ingress = system.ingress
        val proof = system.proofCore
        val protection = system.protection
        val operational = system.operational
        val circuitBypassed = system.circuits.count { it.bypassed }
        val transportLoss = ingress.criticalRejected + ingress.normalRejected + ingress.telemetryShed + proof.rejectedEvents
        val missingCoverage = bus.coverage.sumOf { it.missing + it.partial }
        val captureIncomplete = transportLoss > 0 || root.captureGaps > 0 || missingCoverage > 0 || root.pageCoverage != PageCoverage.FULL

        val captureLabel = when {
            root.captureStatus == CaptureStatus.DISABLED -> "OFF"
            root.pageCoverage == PageCoverage.FULL && !captureIncomplete -> "FULL"
            root.captureStatus == CaptureStatus.READY && root.pageCoverage.ordinal >= PageCoverage.METADATA_ONLY.ordinal -> "PARTIAL"
            root.captureStatus == CaptureStatus.DEGRADED -> "LIMITED"
            root.pageCoverage == PageCoverage.NO_PAGE -> "NO PAGE"
            else -> "LEARNING"
        }
        val userRiskLabel = when {
            protection.coolingOff -> "COOL-OFF"
            protection.settings.lossLimit > 0.0 && protection.netLoss >= protection.settings.lossLimit -> "LOSS LIMIT"
            protection.settings.sessionLimitMinutes > 0 && protection.sessionDurationMs >= protection.settings.sessionLimitMinutes * 60_000L -> "TIME LIMIT"
            else -> "WITHIN LIMITS"
        }
        val integrityLabel = when {
            root.verdict == OverallVerdict.STOP -> "CRITICAL REVIEW"
            root.alerts.isNotEmpty() || pantheon.schemaDrifts > 0 || pantheon.frequencyDrifts > 0 || pantheon.timingAnomalies > 0 -> "REVIEW"
            else -> "OBSERVING"
        }
        val hostLabel = runCatching { URI(root.activeUrl).host.orEmpty() }.getOrDefault("").ifBlank { "no active site" }.take(42)
        val proofLabel = root.proofGrade.name.substringBefore('_')
        val ageSeconds = root.lastMeaningfulEventAtMs.takeIf { it > 0L }
            ?.let { ((System.currentTimeMillis() - it).coerceAtLeast(0L) / 1000L) }

        title.text = when (mode) {
            Mode.BUBBLE -> "⚡"
            Mode.COMPACT -> "⚡ ProofShield · ${root.ring.name}"
            Mode.EXPANDED -> "⚡ ProofShield · ${root.ring.name} · $hostLabel"
        }
        dimensions.text = "Engine ${root.engineHealth.name} · Capture $captureLabel\nIntegrity $integrityLabel · Proof $proofLabel · Risk $userRiskLabel"
        val bonus = BonusObservationHub.snapshot()
        val bonusLabel = when {
            !bonus.enabled -> "Bonus OFF"
            bonus.active -> "BONUS ACTIVE #${bonus.triggerCount}"
            else -> "Bonus ready · ${bonus.triggerCount} seen"
        }
        actionStatus.text = buildString {
            append("Capture $captureLabel · $bonusLabel")
            if (bonus.lastSource.isNotBlank()) append(" · ${bonus.lastSource}")
            if (mbteStatus.isNotBlank()) append("\n$mbteStatus")
        }
        cores.text = buildString {
            append("Shiva ${rootDot(root.shiva, operational[ShieldId.SHIVA])}  Indra ${pantheonDot(pantheon.indra, operational[ShieldId.INDRA])}  Ganesha ${rootDot(root.ganesha, operational[ShieldId.GANESHA])}\n")
            append("Chandra ${pantheonDot(pantheon.chandra, operational[ShieldId.CHANDRA])}  Surya ${pantheonDot(pantheon.surya, operational[ShieldId.SURYA])}  Krishna ${rootDot(root.krishna, operational[ShieldId.KRISHNA])}\n")
            append("Lakshmi ${pantheonDot(pantheon.lakshmi, operational[ShieldId.LAKSHMI])}  Arjuna ${rootDot(root.arjuna, operational[ShieldId.ARJUNA])}  Parvati ${proofDot(proofLabel, operational[ShieldId.PARVATI])}")
        }
        metrics.text = buildString {
            append("Evidence ${bus.accepted} · Chained ${proof.chainedEvents} · Loss $transportLoss\n")
            append("Notices pending ${notifier.queuedCount()} · Overflow ${notifier.overflowCount()}\n")
            append("Bonus triggers ${bonus.triggerCount} · Active ${if (bonus.active) "yes" else "no"}\n")
            append("Queues C/N/T ${ingress.queuedCritical}/${ingress.queuedNormal}/${ingress.queuedTelemetry} · High ${ingress.highWatermark}\n")
            append("Coverage ${root.pageCoverage.name} · Decoder ${root.decoderLevel.name} · Opaque ${root.opaquePayloads} · Gaps ${root.captureGaps}\n")
            append("Valid rounds ${root.completeRounds} · Partial ${root.partialRounds} · RTP ${root.observedRtp?.let { String.format(Locale.US, "%.2f%%", it) } ?: "hidden until 21 valid rounds"}\n")
            append("Balance updates ${root.balanceUpdates} · Config ${root.configurationObservations} · Outcome-only ${root.outcomeOnlyObservations}\n")
            append("Provider learning ${root.providerAdapterStatus} · Estimated confidence ${String.format(Locale.US, "%.0f%%", root.providerAdapterConfidence * 100f)} · Endpoints ${root.providerEndpointPatterns}\n")
            append("Mapped fields ${root.providerMappedFields} · Schema paths ${root.providerSchemaPaths}${root.providerLastRevisionReason.takeIf(String::isNotBlank)?.let { " · ${it.take(72)}" }.orEmpty()}\n")
            append("Adapter ${root.providerAdapterId.take(10).ifBlank { "none" }} · Revision ${root.providerAdapterVersion} · Reconciled ${root.providerReconciledRounds}/${root.completeRounds} · Gates ${if (root.providerValidationGatesPassed) "passed" else "pending"}\n")
            append("Adapter store ${if (root.providerPersistenceHealthy) "healthy" else "DEGRADED"} · Saved ${root.providerPersistedAdapters}${root.providerPersistenceMessage.takeIf(String::isNotBlank)?.let { " · ${it.take(72)}" }.orEmpty()}\n")
            append("Financial interpretation ${if (root.providerFinancialAnalysisSuspended) "SUSPENDED" else "enabled"} · Suppressed ${root.providerSuppressedFinancialEvents}\n")
            val wsHash = root.lastWebsocketFrameHash.take(12).ifBlank { if (root.sensitiveWebsocketFrames > 0L) "withheld" else "none" }
            val wsScope = if (root.lastWebsocketHashComplete) "complete" else "bounded/withheld"
            append("WebSocket ${root.websocketFrames} · Sensitive ${root.sensitiveWebsocketFrames} · Last ${root.lastWebsocketFrameBytes} B ${root.lastWebsocketDirection.ifBlank { "unknown" }} · $wsHash $wsScope\n")
            append("Provider ${root.providerIdentity}@${root.providerHost.ifBlank { "unknown" }} · Circuits $circuitBypassed · Snapshot ${if (system.consistent) "stable" else "retry"} · Last ${ageSeconds?.let { "${it}s" } ?: "none"}")
        }
        detail.text = when {
            !system.consistent -> "Shield state changed during this render. Values are conservative and will refresh automatically."
            protection.coolingOff -> "Cool-off active. Game navigation remains blocked until the timer ends."
            ingress.criticalRejected > 0 || proof.rejectedEvents > 0 || proof.journalWriteFailures > 0 || proof.journalFullRejections > 0 -> "Critical evidence durability/transport loss occurred. Export an incident before relying on any conclusion."
            root.completeRounds == 0 -> "No complete financial round has been reconstructed. Engine readiness is not proof readiness."
            captureIncomplete -> "Evidence coverage is incomplete. Findings are observations or incompatibilities, not proof of operator intent, and do not predict the next result."
            integrityLabel != "OBSERVING" -> root.proofExplanation
            else -> "Dynamic coverage follows the active page automatically; no website registration is required."
        }
        title.setTextColor(0xFFFFFFFF.toInt())
    }

    private fun applyMode() {
        when (mode) {
            Mode.BUBBLE -> {
                dimensions.visibility = View.GONE
                expanded.visibility = View.GONE
                hud.layoutParams = (hud.layoutParams as FrameLayout.LayoutParams).apply { width = dp(54) }
                hud.setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            Mode.COMPACT -> {
                dimensions.visibility = View.VISIBLE
                expanded.visibility = View.GONE
                hud.layoutParams = (hud.layoutParams as FrameLayout.LayoutParams).apply { width = dp(280) }
                hud.setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            Mode.EXPANDED -> {
                dimensions.visibility = View.VISIBLE
                expanded.visibility = View.VISIBLE
                hud.layoutParams = (hud.layoutParams as FrameLayout.LayoutParams).apply { width = dp(320) }
                hud.setPadding(dp(14), dp(12), dp(14), dp(12))
            }
        }
        val desiredWidth = when (mode) { Mode.BUBBLE -> dp(54); Mode.COMPACT -> dp(280); Mode.EXPANDED -> dp(320) }
        (hud.layoutParams as FrameLayout.LayoutParams).let { params ->
            params.width = if (host.width > 0) desiredWidth.coerceAtMost((host.width - dp(24)).coerceAtLeast(1)) else desiredWidth
            hud.layoutParams = params
        }
        if (mode == Mode.EXPANDED && host.height > 0) {
            expanded.layoutParams = expanded.layoutParams.apply { height = (host.height * 0.55f).toInt().coerceAtLeast(1) }
        }
        hud.post { if (enabled.get()) restorePosition() }
    }

    private fun installHeaderInteraction() {
        title.setOnClickListener {
            mode = when (mode) {
                Mode.BUBBLE -> Mode.COMPACT
                Mode.COMPACT -> Mode.EXPANDED
                Mode.EXPANDED -> Mode.BUBBLE
            }
            prefs.edit().putString(KEY_MODE, mode.name).apply()
            applyMode()
            renderSafely()
        }
        title.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = hud.x
                    startY = hud.y
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) dragged = true
                    if (dragged) {
                        val maxX = (host.width - hud.width).coerceAtLeast(0).toFloat()
                        val maxY = (host.height - hud.height).coerceAtLeast(0).toFloat()
                        hud.x = (startX + dx).coerceIn(0f, maxX)
                        hud.y = (startY + dy).coerceIn(0f, maxY)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragged) persistPosition() else title.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
    }

    private fun persistPosition() {
        val maxX = (host.width - hud.width).coerceAtLeast(1).toFloat()
        val maxY = (host.height - hud.height).coerceAtLeast(1).toFloat()
        prefs.edit().putFloat(KEY_X, (hud.x / maxX).coerceIn(0f, 1f))
            .putFloat(KEY_Y, (hud.y / maxY).coerceIn(0f, 1f)).apply()
    }

    private fun restorePosition() {
        val maxX = (host.width - hud.width).coerceAtLeast(0).toFloat()
        val maxY = (host.height - hud.height).coerceAtLeast(0).toFloat()
        hud.x = prefs.getFloat(KEY_X, 0.94f).coerceIn(0f, 1f) * maxX
        hud.y = prefs.getFloat(KEY_Y, 0.82f).coerceIn(0f, 1f) * maxY
    }

    private fun rootDot(health: ModuleHealth, operational: Boolean?): String = if (operational == false) "×" else when (health) {
        ModuleHealth.LEARNING -> "◌"
        ModuleHealth.ACTIVE -> "●"
        ModuleHealth.WARNING -> "▲"
        ModuleHealth.CRITICAL -> "■"
    }

    private fun pantheonDot(health: PantheonHealth, operational: Boolean?): String = if (operational == false) "×" else when (health) {
        PantheonHealth.LEARNING -> "◌"
        PantheonHealth.ACTIVE -> "●"
        PantheonHealth.WARNING -> "▲"
        PantheonHealth.CRITICAL -> "■"
    }

    private fun proofDot(proofGrade: String, operational: Boolean?): String = when {
        operational == false -> "×"
        proofGrade == "P0" -> "◌"
        proofGrade == "P1" -> "●"
        else -> "▲"
    }

    private fun reportFailure(component: String, error: Throwable) {
        ShieldDispatchers.analysisScope.launch { errorSink(component, error) }
    }

    private fun dp(value: Int): Int = (value * host.resources.displayMetrics.density).toInt()

    private companion object {
        const val MAX_DRAIN_PER_TICK = 3
        const val PREFS = "pantheon_hud"
        const val KEY_MODE = "mode"
        const val KEY_X = "x_fraction"
        const val KEY_Y = "y_fraction"
        const val KEY_CAPTURE_ENABLED = "capture_enabled"
        const val KEY_BONUS_ENABLED = "bonus_enabled"
    }
}
