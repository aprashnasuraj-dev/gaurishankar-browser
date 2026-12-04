package com.gaurishankar.pantheon

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.app.AlertDialog
import android.app.Activity

/**
 * Stable launcher process. It remains underneath the isolated :browser process until Gecko or the
 * in-process WebView fallback reports readiness. If the Gecko process dies natively, this Activity
 * resumes and offers retry, diagnostics, or a main-process basic browser instead of closing the app.
 */
class SplashActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var recoveryPanel: LinearLayout
    private lateinit var recoveryMessage: TextView
    private var browserLaunchAttempted = false
    private var pausedForBrowser = false
    private var browserReady = false
    private var receiverRegistered = false

    private val browserSignalReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BrowserProcessSignals.ACTION_BROWSER_READY -> {
                    browserReady = true
                    val engine = intent.getStringExtra(BrowserProcessSignals.EXTRA_ENGINE).orEmpty()
                    CrashRecorder.stage(this@SplashActivity, "browser_process_ready_signal", engine)
                    finish()
                }
                BrowserProcessSignals.ACTION_BROWSER_FAILED -> {
                    val reason = intent.getStringExtra(BrowserProcessSignals.EXTRA_REASON).orEmpty()
                    showRecovery("Browser process reported a startup failure.\n${reason.take(240)}")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashRecorder.stage(this, "splash_activity_onCreate")
        setContentView(R.layout.activity_splash)
        status = findViewById(R.id.splashStatus)
        recoveryPanel = findViewById(R.id.splashRecoveryPanel)
        recoveryMessage = findViewById(R.id.splashRecoveryMessage)
        registerBrowserSignals()
        wireRecoveryControls()
        window.decorView.post { launchGeckoBrowser() }
    }

    private fun registerBrowserSignals() {
        val filter = IntentFilter().apply {
            addAction(BrowserProcessSignals.ACTION_BROWSER_READY)
            addAction(BrowserProcessSignals.ACTION_BROWSER_FAILED)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(browserSignalReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(browserSignalReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun wireRecoveryControls() {
        findViewById<Button>(R.id.splashRetryButton).setOnClickListener { launchGeckoBrowser() }
        findViewById<Button>(R.id.splashBasicButton).setOnClickListener {
            CrashRecorder.stage(this, "user_selected_main_process_basic_browser")
            startActivity(Intent(this, BasicBrowserActivity::class.java))
            finish()
        }
        findViewById<Button>(R.id.splashDiagnosticsButton).setOnClickListener { showDiagnostics() }
    }

    private fun launchGeckoBrowser() {
        recoveryPanel.visibility = View.GONE
        status.text = "Starting Golden Kernel safely…"
        browserReady = false
        browserLaunchAttempted = true
        pausedForBrowser = false
        CrashRecorder.stage(this, "launching_isolated_browser_process")
        runCatching {
            startActivity(Intent(this, com.gaurishankar.browser.MainActivity::class.java))
        }.onFailure { error ->
            val file = CrashRecorder.recordHandled(this, "launch_browser_activity", error)
            showRecovery("Android could not launch the Gecko process.\n${error.javaClass.simpleName}: ${error.message.orEmpty()}\n${file.absolutePath}")
        }
    }

    override fun onPause() {
        if (browserLaunchAttempted && !browserReady) pausedForBrowser = true
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (!browserLaunchAttempted || !pausedForBrowser || browserReady) return
        window.decorView.postDelayed({
            if (!browserReady && hasWindowFocus()) {
                val lastStage = CrashRecorder.lastStage(this).replace('\n', ' ').take(360)
                showRecovery(
                    "The isolated Gecko process ended before reporting readiness. " +
                        "This may indicate a native crash or an early runtime exception.\n\nLast stage: " +
                        lastStage.ifBlank { "not available" }
                )
            }
        }, 350)
    }

    private fun launchEcho(reason: String) {
        if (browserReady) return
        browserReady = true
        CrashRecorder.stage(this, "routing_to_main_process_echo", reason)
        runCatching {
            startActivity(Intent(this, BasicBrowserActivity::class.java).putExtra("hydra_reason", reason.take(240)))
            finish()
        }.onFailure { error ->
            showRecovery("Echo could not launch: ${error.message.orEmpty()}")
        }
    }

    private fun showRecovery(message: String) {
        CrashRecorder.stage(this, "splash_recovery_visible", message)
        status.text = "Recovery mode"
        recoveryMessage.text = buildString {
            append(message)
            append("\n\nThe app is still running. Retry Gecko, open the basic browser, or inspect diagnostics.")
            CrashRecorder.latestCrashFile(this@SplashActivity)?.let {
                append("\nCrash log: ${it.absolutePath}")
            }
        }
        recoveryPanel.visibility = View.VISIBLE
    }

    private fun showDiagnostics() {
        val diagnostics = CrashRecorder.diagnosticsText(this)
        AlertDialog.Builder(this)
            .setTitle("Startup diagnostics")
            .setMessage(diagnostics.take(48_000))
            .setPositiveButton("Copy") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Gaurishankar diagnostics", diagnostics))
                Toast.makeText(this, "Diagnostics copied.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    override fun onDestroy() {
        if (receiverRegistered) runCatching { unregisterReceiver(browserSignalReceiver) }
        super.onDestroy()
    }
}
