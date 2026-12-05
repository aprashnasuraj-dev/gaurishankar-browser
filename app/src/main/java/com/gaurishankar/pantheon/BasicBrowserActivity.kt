package com.gaurishankar.pantheon

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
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
import com.gaurishankar.pantheon.ui.HudManager
import com.gaurishankar.pantheon.userprotection.ProtectionAction
import android.app.AlertDialog
import android.app.Activity
import java.net.URLEncoder

/** Main-process Echo/Beacon activity used when the isolated Prime process dies natively. */
class BasicBrowserActivity : Activity(), BrowserEngineHost {
    private lateinit var frame: FrameLayout
    private lateinit var address: EditText
    private lateinit var progress: ProgressBar
    private lateinit var overlayHost: FrameLayout
    private var coordinator: ShieldCoordinator? = null
    private var router: ShieldRouter? = null
    private var lastUrl = START_URL
    private var desktopMode = false
    private var hudManager: HudManager? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        desktopMode = SiteMode.read(this)
        CrashRecorder.stage(this, "echo_activity_onCreate")
        setContentView(R.layout.activity_browser)
        frame = findViewById(R.id.browserFrame)
        address = findViewById(R.id.addressField)
        address.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        progress = findViewById(R.id.pageProgress)
        overlayHost = findViewById(R.id.pantheonOverlayHost)
        findViewById<TextView>(R.id.engineStartupStatus).text = "Starting Echo Shield…"
        findViewById<LinearLayout>(R.id.recoveryPanel).visibility = View.GONE
        wireControls()
        installBackHandler()

        ShieldRuntimeHolder.startAsync(applicationContext) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { activeCoordinator ->
                    coordinator = activeCoordinator
                    activeCoordinator.setProtectionActionListener(::handleProtectionAction)
                    startHud(activeCoordinator)
                    val beacon = BeaconMonitor(applicationContext, activeCoordinator)
                    router = ShieldRouter(activeCoordinator, primeFactory = { null }, echoFactory = { EchoEngine(frame, this, activeCoordinator) }, beacon = beacon, initialDesktopMode = desktopMode)
                    activeCoordinator.bindPantheonRouter(requireNotNull(router))
                    val ring = router?.start(lastUrl)
                    findViewById<TextView>(R.id.engineStartupStatus).apply {
                        visibility = if (ring == ShieldRing.ECHO) View.GONE else View.VISIBLE
                        if (ring != ShieldRing.ECHO) text = "Echo unavailable; Beacon monitoring only."
                    }
                }.onFailure { error ->
                    CrashRecorder.recordHandled(this, "echo_initialization", error)
                    findViewById<TextView>(R.id.engineStartupStatus).text = "Echo failed; Beacon unavailable."
                }
            }
        }
    }

    private fun wireControls() {
        findViewById<Button>(R.id.backButton).setOnClickListener { if (router?.goBack() != true) finish() }
        findViewById<Button>(R.id.forwardButton).setOnClickListener { router?.goForward() }
        findViewById<Button>(R.id.reloadButton).setOnClickListener { router?.reload() }
        findViewById<Button>(R.id.goButton).setOnClickListener { navigate(address.text.toString()) }
        findViewById<Button>(R.id.homeButton).setOnClickListener { navigate(HOME_URL) }
        findViewById<Button>(R.id.browserMenuButton).setOnClickListener { showBrowserMenu(it) }
        address.setOnEditorActionListener { _, actionId, event ->
            val go = actionId == EditorInfo.IME_ACTION_GO ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (go) navigate(address.text.toString())
            go
        }
        findViewById<Button>(R.id.retryGeckoButton).visibility = View.GONE
        findViewById<Button>(R.id.continueBasicButton).visibility = View.GONE
        findViewById<Button>(R.id.viewDiagnosticsButton).setOnClickListener { showDiagnostics() }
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

    private fun navigate(raw: String) {
        val trimmed = raw.trim()
        val target = when {
            trimmed.isBlank() -> START_URL
            trimmed.startsWith("about:") || trimmed.startsWith("data:") || trimmed.contains("://") -> trimmed
            trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(trimmed, Charsets.UTF_8.name())
        }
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

    override fun onEngineLocation(url: String) { runOnUiThread { lastUrl = url; if (!address.hasFocus()) address.setText(url) } }
    override fun onEngineProgress(progress: Int, visible: Boolean) { runOnUiThread { this.progress.progress = progress; this.progress.visibility = if (visible) View.VISIBLE else View.GONE } }
    override fun onEngineFinding(message: String) = Unit
    override fun onPrimeFailure(error: Throwable) = Unit
    override fun dispatchTouchEvent(event: MotionEvent): Boolean { router?.onTouchEvent(event); return super.dispatchTouchEvent(event) }

    private fun startHud(coordinator: ShieldCoordinator) {
        hudManager?.stop()
        hudManager = HudManager(this, overlayHost, coordinator).also { it.start() }
    }

    private fun showBrowserMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "Home")
            menu.add(0, 2, 1, "Copy address")
            menu.add(0, 3, 2, "Share page")
            menu.add(0, 4, 3, "Diagnostics and protection")
            menu.add(0, 5, 4, "Pause and cool-off")
            menu.add(0, 6, 5, "Export incident evidence")
            menu.add(0, 8, 7, "Show Pantheon HUD")
            menu.add(0, 9, 8, "Passwords and autofill")
            menu.add(0, 10, 9, "Desktop site").apply { isCheckable = true; isChecked = desktopMode }
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> navigate(HOME_URL)
                    2 -> {
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Page URL", lastUrl))
                        Toast.makeText(this@BasicBrowserActivity, "Address copied", Toast.LENGTH_SHORT).show()
                    }
                    3 -> startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, lastUrl)
                    }, "Share page"))
                    4 -> showDiagnostics()
                    5 -> coordinator?.pauseAndCoolOff("User selected Pause and cool-off")
                    6 -> exportIncident()
                    8 -> hudManager?.showExpanded()
                    9 -> showPasswordSettings(this@BasicBrowserActivity)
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

    private fun showDiagnostics() {
        val active = coordinator
        val diagnostics = buildString {
            append(CrashRecorder.diagnosticsText(this@BasicBrowserActivity))
            if (active != null) {
                appendLine("--- Shield state ---")
                appendLine("ShieldState=${active.stateStore.snapshot()}")
                appendLine("EvidenceBus=${active.evidenceBusSnapshot()}")
                appendLine("ProofCore=${active.proofCoreSnapshot()}")
                appendLine("UserProtection=${active.protectionSnapshot()}")
            }
        }
        startActivity(android.content.Intent(this, DiagnosticsActivity::class.java).putExtra(DiagnosticsActivity.EXTRA_DIAGNOSTICS, diagnostics.take(64_000)))
    }

    private fun exportIncident() {
        val active = coordinator ?: run { Toast.makeText(this, "Shield is not ready yet.", Toast.LENGTH_SHORT).show(); return }
        IncidentExporter.export(this, active) { result -> runOnUiThread {
            result.onSuccess { IncidentExporter.share(this, it) }
                .onFailure { Toast.makeText(this, "Evidence export failed: ${it.message}", Toast.LENGTH_LONG).show() }
        } }
    }

    private fun handleProtectionAction(action: ProtectionAction) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (action.shouldCloseGame) {
                lastUrl = action.neutralUrl
                router?.navigate(action.neutralUrl)
                address.setText(action.neutralUrl)
            }
            AlertDialog.Builder(this).setTitle(action.title)
                .setMessage("${action.explanation}\n\nRecommended action: ${action.nextAction}")
                .setPositiveButton("Review", null)
                .setNeutralButton(if (action.exportRecommended) "Export evidence" else "Diagnostics") { _, _ ->
                    if (action.exportRecommended) exportIncident() else showDiagnostics()
                }.show()
        }
    }

    override fun onDestroy() { coordinator?.setProtectionActionListener(null); hudManager?.stop(); hudManager = null; router?.destroy(); super.onDestroy() }
    companion object { private const val START_URL = "about:blank"; private const val HOME_URL = "https://www.google.com" }
}
