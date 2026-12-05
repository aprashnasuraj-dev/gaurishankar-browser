package com.gaurishankar.pantheon

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import android.app.AlertDialog
import android.app.Activity
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicBoolean
import com.gaurishankar.pantheon.ui.HudManager
import com.gaurishankar.pantheon.userprotection.ProtectionAction

/** Hydra shell. It has no compile-time GeckoView dependency. */
open class BrowserActivity : Activity(), BrowserEngineHost {
    private lateinit var browserFrame: FrameLayout
    private lateinit var address: EditText
    private lateinit var progress: ProgressBar
    private lateinit var backButton: Button
    private lateinit var forwardButton: Button
    private lateinit var reloadButton: Button
    private lateinit var goButton: Button
    private lateinit var overlayHost: FrameLayout
    private lateinit var startupStatus: TextView
    private lateinit var recoveryPanel: LinearLayout
    private lateinit var recoveryMessage: TextView

    private var coordinator: ShieldCoordinator? = null
    private var router: ShieldRouter? = null
    private var beacon: BeaconMonitor? = null
    private var lastUrl = START_URL
    private var desktopMode = false
    private var hudManager: HudManager? = null
    private var immersive = false
    private val readySignalSent = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        desktopMode = SiteMode.read(this)
        CrashRecorder.stage(this, "hydra_activity_onCreate")
        setContentView(R.layout.activity_browser)
        bindViews()
        wireControls()
        installBackHandler()
        startupStatus.text = "Starting Pantheon Rich Shield…"

        ShieldRuntimeHolder.startAsync(applicationContext) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { activeCoordinator ->
                    coordinator = activeCoordinator
                    activeCoordinator.setProtectionActionListener(::handleProtectionAction)
                    startHud(activeCoordinator)
                    val activeBeacon = BeaconMonitor(applicationContext, activeCoordinator)
                    beacon = activeBeacon
                    val activeRouter = ShieldRouter(
                        coordinator = activeCoordinator,
                        primeFactory = { createPrimeReflectively(activeCoordinator) },
                        echoFactory = { EchoEngine(browserFrame, this, activeCoordinator) },
                        beacon = activeBeacon,
                        initialDesktopMode = desktopMode
                    )
                    router = activeRouter
                    activeCoordinator.bindPantheonRouter(activeRouter)
                    val ring = activeRouter.start(lastUrl)
                    startupStatus.visibility = if (ring == ShieldRing.BEACON) View.VISIBLE else View.GONE
                    if (ring == ShieldRing.BEACON) {
                        startupStatus.text = "Browser engines unavailable; Beacon remains active."
                        recoveryMessage.text = "No browsing engine is available. Restart Prime or try Echo."
                        recoveryPanel.visibility = View.VISIBLE
                    } else notifyBrowserReady(ring.name.lowercase())
                }.onFailure { error ->
                    CrashRecorder.recordHandled(this, "hydra_initialization", error)
                    startupStatus.text = "Pantheon initialization failed. Open diagnostics."
                    showDiagnosticsButton(error.message.orEmpty())
                }
            }
        }
    }

    private fun bindViews() {
        browserFrame = findViewById(R.id.browserFrame)
        address = findViewById(R.id.addressField)
        address.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        progress = findViewById(R.id.pageProgress)
        backButton = findViewById(R.id.backButton)
        forwardButton = findViewById(R.id.forwardButton)
        reloadButton = findViewById(R.id.reloadButton)
        goButton = findViewById(R.id.goButton)
        overlayHost = findViewById(R.id.pantheonOverlayHost)
        startupStatus = findViewById(R.id.engineStartupStatus)
        recoveryPanel = findViewById(R.id.recoveryPanel)
        recoveryMessage = findViewById(R.id.recoveryMessage)
    }

    private fun wireControls() {
        backButton.setOnClickListener { if (router?.goBack() != true) finish() }
        forwardButton.setOnClickListener { router?.goForward() }
        reloadButton.setOnClickListener { router?.reload() }
        goButton.setOnClickListener { navigate(address.text.toString()) }
        findViewById<Button>(R.id.homeButton).setOnClickListener { navigate(HOME_URL) }
        findViewById<Button>(R.id.browserMenuButton).setOnClickListener { showBrowserMenu(it) }
        address.setOnEditorActionListener { _, actionId, event ->
            val go = actionId == EditorInfo.IME_ACTION_GO ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (go) navigate(address.text.toString())
            go
        }
        findViewById<Button>(R.id.retryGeckoButton).apply {
            text = "Restart Prime"
            setOnClickListener { restartPrimeProcess() }
        }
        findViewById<Button>(R.id.continueBasicButton).apply {
            text = "Use Echo"
            setOnClickListener {
                recoveryPanel.visibility = View.GONE
                val ring = router?.routeEcho(lastUrl, "Echo selected by user")
                if (ring == ShieldRing.ECHO) { startupStatus.visibility = View.GONE; notifyBrowserReady("echo") }
                else recoveryPanel.visibility = View.VISIBLE
            }
        }
        findViewById<Button>(R.id.viewDiagnosticsButton).setOnClickListener { showDiagnostics() }
    }

    private fun createPrimeReflectively(activeCoordinator: ShieldCoordinator): BrowserEngine? {
        return runCatching {
            val type = Class.forName(PRIME_ENGINE_CLASS)
            val constructor = type.getConstructor(
                FrameLayout::class.java,
                BrowserEngineHost::class.java,
                ShieldCoordinator::class.java
            )
            constructor.newInstance(browserFrame, this, activeCoordinator) as BrowserEngine
        }.onFailure { error ->
            CrashRecorder.recordHandled(this, "prime_class_loading", error)
        }.getOrNull()
    }


    /**
     * GeckoRuntime cannot be constructed twice in one process after a partial initialization.
     * Retry therefore crosses the isolated-process boundary instead of calling the constructor again.
     */
    private fun restartPrimeProcess() {
        CrashRecorder.stage(this, "prime_process_restart_requested", BrowserRuntimeHolderState.summary())
        recoveryPanel.visibility = View.GONE
        startupStatus.visibility = View.VISIBLE
        startupStatus.text = "Restarting Prime in a fresh process…"
        val intent = Intent(this, SplashActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("hydra_prime_retry", true)
        }
        runCatching { startActivity(intent) }
            .onFailure { error ->
                CrashRecorder.recordHandled(this, "prime_process_restart_launch", error)
                router?.routeEcho(lastUrl, "Prime restart unavailable; Echo remains active")
                return
            }
        Handler(Looper.getMainLooper()).postDelayed({
            finish()
            Process.killProcess(Process.myPid())
        }, 180L)
    }

    private fun navigate(raw: String) {
        val target = normalizeInput(raw)
        if (coordinator?.isNavigationAllowed(target) == false) {
            Toast.makeText(this, "Cool-off is active. Review the session before returning to a game page.", Toast.LENGTH_LONG).show()
            return
        }
        lastUrl = target
        address.clearFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
            ?.hideSoftInputFromWindow(address.windowToken, 0)
        val activeRouter = router
        if (activeRouter == null) {
            Toast.makeText(this, "Browser is starting; address queued", Toast.LENGTH_SHORT).show()
        } else if (activeRouter.active() == null) {
            Toast.makeText(this, "Browser engine unavailable; retry from diagnostics", Toast.LENGTH_LONG).show()
        } else activeRouter.navigate(target)
    }

    private fun normalizeInput(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return START_URL
        if (trimmed.startsWith("about:") || trimmed.startsWith("data:") || trimmed.contains("://")) return trimmed
        return if (trimmed.contains('.') && !trimmed.contains(' ')) "https://$trimmed"
        else "https://www.google.com/search?q=" + URLEncoder.encode(trimmed, Charsets.UTF_8.name())
    }

    override fun onEngineLocation(url: String) {
        runOnUiThread {
            lastUrl = url
            if (!address.hasFocus()) address.setText(url)
        }
    }

    override fun onEngineProgress(progress: Int, visible: Boolean) {
        runOnUiThread {
            this.progress.progress = progress.coerceIn(0, 100)
            this.progress.visibility = if (visible) View.VISIBLE else View.GONE
        }
    }

    override fun onEngineFinding(message: String) {
        coordinator?.stateStore?.alert(message)
    }

    override fun onPrimeFailure(error: Throwable) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val file = CrashRecorder.recordHandled(this, "prime_runtime", error)
            val ring = router?.routeEcho(lastUrl, "Prime failed; Echo active") ?: ShieldRing.BEACON
            if (ring == ShieldRing.ECHO) { startupStatus.visibility = View.GONE; notifyBrowserReady("echo") }
            recoveryMessage.text = "Prime failed: ${error.javaClass.simpleName}: ${error.message.orEmpty().take(180)}\nPantheon routed to ${ring.name}.\n${file.absolutePath}"
            recoveryPanel.visibility = View.VISIBLE
            findViewById<TextView>(R.id.alertBanner).apply {
                text = if (ring == ShieldRing.ECHO) "Pantheon: Echo — active WebView analysis" else "Pantheon: Beacon — system monitoring active"
                visibility = View.VISIBLE
            }
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        router?.onTouchEvent(event)
        return super.dispatchTouchEvent(event)
    }

    private fun installBackHandler() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) { handleBackNavigation() }
        }
    }

    private fun handleBackNavigation() {
        if (router?.goBack() != true) finish()
    }

    @Deprecated("Framework fallback for Android 12L and below")
    override fun onBackPressed() { handleBackNavigation() }

    private fun startHud(activeCoordinator: ShieldCoordinator) {
        hudManager?.stop()
        hudManager = HudManager(this, overlayHost, activeCoordinator).also { it.start() }
    }

    private fun showBrowserMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "Home")
            menu.add(0, 2, 1, "Copy address")
            menu.add(0, 3, 2, "Share page")
            menu.add(0, 4, 3, if (immersive) "Exit immersive" else "Immersive mode")
            menu.add(0, 5, 4, "Diagnostics and protection")
            menu.add(0, 6, 5, "Pause and cool-off")
            menu.add(0, 7, 6, "Export incident evidence")
            menu.add(0, 8, 7, "Show Pantheon HUD")
            menu.add(0, 9, 8, "Passwords and autofill")
            menu.add(0, 10, 9, "Desktop site").apply { isCheckable = true; isChecked = desktopMode }
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> navigate(HOME_URL)
                    2 -> {
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Page URL", lastUrl))
                        Toast.makeText(this@BrowserActivity, "Address copied", Toast.LENGTH_SHORT).show()
                    }
                    3 -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"; putExtra(Intent.EXTRA_TEXT, lastUrl)
                    }, "Share page"))
                    4 -> toggleImmersive()
                    5 -> showDiagnostics()
                    6 -> coordinator?.pauseAndCoolOff("User selected Pause and cool-off")
                    7 -> exportIncident()
                    8 -> hudManager?.showExpanded()
                    9 -> showPasswordSettings(this@BrowserActivity)
                    10 -> changeSiteMode(!desktopMode)
                }
                true
            }
            show()
        }
    }

    private fun changeSiteMode(enabled: Boolean) {
        runCatching { router?.setDesktopMode(enabled) }.onSuccess {
            desktopMode = enabled
            SiteMode.write(this, enabled)
            Toast.makeText(this, if (enabled) "Desktop site enabled" else "Mobile site enabled", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "Could not change site mode; retry after loading", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onPageLoadFailed() {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) Toast.makeText(this, "Page could not load. Check connection and retry.", Toast.LENGTH_SHORT).show()
        }
    }

    @Suppress("DEPRECATION")
    private fun toggleImmersive() {
        immersive = !immersive
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(!immersive)
            window.insetsController?.apply {
                if (immersive) hide(android.view.WindowInsets.Type.systemBars()) else show(android.view.WindowInsets.Type.systemBars())
                systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (immersive) {
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            } else View.SYSTEM_UI_FLAG_VISIBLE
        }
    }

    private fun showDiagnosticsButton(reason: String) {
        recoveryMessage.text = "Pantheon startup failed: ${reason.take(240)}"
        recoveryPanel.visibility = View.VISIBLE
    }

    private fun showDiagnostics() {
        val active = coordinator
        val diagnostics = buildString {
            append(CrashRecorder.diagnosticsText(this@BrowserActivity))
            if (active != null) {
                appendLine("--- Shield state ---")
                appendLine("ShieldState=${active.stateStore.snapshot()}")
                appendLine("EvidenceBus=${active.evidenceBusSnapshot()}")
                appendLine("ProofCore=${active.proofCoreSnapshot()}")
                appendLine("UserProtection=${active.protectionSnapshot()}")
            }
        }
        startActivity(Intent(this, DiagnosticsActivity::class.java).putExtra(DiagnosticsActivity.EXTRA_DIAGNOSTICS, diagnostics.take(64_000)))
    }

    private fun exportIncident() {
        val active = coordinator ?: run {
            Toast.makeText(this, "Shield is not ready yet.", Toast.LENGTH_SHORT).show(); return
        }
        IncidentExporter.export(this, active) { result ->
            runOnUiThread {
                result.onSuccess { IncidentExporter.share(this, it) }
                    .onFailure { Toast.makeText(this, "Evidence export failed: ${it.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun handleProtectionAction(action: ProtectionAction) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (action.shouldCloseGame) {
                lastUrl = action.neutralUrl
                router?.navigate(action.neutralUrl)
                address.setText(action.neutralUrl)
            }
            AlertDialog.Builder(this)
                .setTitle(action.title)
                .setMessage("${action.explanation}\n\nRecommended action: ${action.nextAction}")
                .setPositiveButton("Review", null)
                .setNeutralButton(if (action.exportRecommended) "Export evidence" else "Diagnostics") { _, _ ->
                    if (action.exportRecommended) exportIncident() else showDiagnostics()
                }
                .show()
        }
    }

    private fun notifyBrowserReady(engine: String) {
        if (!readySignalSent.compareAndSet(false, true)) return
        CrashRecorder.stage(this, "hydra_ready", engine)
        sendBroadcast(android.content.Intent(BrowserProcessSignals.ACTION_BROWSER_READY).setPackage(packageName).putExtra(BrowserProcessSignals.EXTRA_ENGINE, engine))
    }

    override fun onDestroy() {
        coordinator?.setProtectionActionListener(null)
        hudManager?.stop()
        hudManager = null
        router?.destroy()
        router = null
        super.onDestroy()
    }

    companion object {
        private const val START_URL = "about:blank"
        private const val HOME_URL = "https://www.google.com"
        private const val PRIME_ENGINE_CLASS = "com.gaurishankar.pantheon.PrimeEngine"
    }
}
