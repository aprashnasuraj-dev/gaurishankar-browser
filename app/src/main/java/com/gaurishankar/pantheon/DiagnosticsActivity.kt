package com.gaurishankar.pantheon

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.gaurishankar.pantheon.userprotection.ProtectionSettings
import com.gaurishankar.pantheon.userprotection.UserProtectionManager

class DiagnosticsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Pantheon diagnostics"
        val protection = UserProtectionManager(this)
        val settings = protection.settings()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }

        val suppliedDiagnostics = intent.getStringExtra(EXTRA_DIAGNOSTICS).orEmpty()
        var currentDiagnostics = buildDiagnostics(suppliedDiagnostics)
        val diagnosticsView = TextView(this).apply {
            text = currentDiagnostics.take(MAX_DIAGNOSTIC_CHARS)
            setTextIsSelectable(true)
        }
        root.addView(
            diagnosticsView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        root.addView(TextView(this).apply {
            text = "\nDynamic Shield coverage\nProofShield follows every page opened in Pantheon automatically. No website registration, allow-list, or per-site Shield URL is required. Coverage is reported independently as Full, Partial, Metadata-only, or Unsupported."
        })

        root.addView(Button(this).apply {
            text = "Re-run structured Shield self-test"
            setOnClickListener {
                currentDiagnostics = buildDiagnostics(suppliedDiagnostics)
                diagnosticsView.text = currentDiagnostics.take(MAX_DIAGNOSTIC_CHARS)
                Toast.makeText(this@DiagnosticsActivity, "Shield self-test refreshed", Toast.LENGTH_SHORT).show()
            }
        })

        root.addView(TextView(this).apply { text = "\nUser protection settings" })
        val session = numberField("Session limit (minutes, 0 disables)", settings.sessionLimitMinutes.toString())
        val loss = decimalField("Loss limit (0 disables)", settings.lossLimit.toString())
        val coolOff = numberField("Cool-off duration (minutes)", settings.coolOffMinutes.toString())
        listOf(session, loss, coolOff).forEach(root::addView)

        root.addView(Button(this).apply {
            text = "Save protection settings"
            setOnClickListener {
                val updated = ProtectionSettings(
                    sessionLimitMinutes = session.text.toString().toIntOrNull() ?: 0,
                    lossLimit = loss.text.toString().toDoubleOrNull() ?: 0.0,
                    coolOffMinutes = coolOff.text.toString().toIntOrNull() ?: 15,
                    neutralUrl = settings.neutralUrl
                ).sanitized()
                protection.update(updated)
                Toast.makeText(this@DiagnosticsActivity, "Protection settings saved", Toast.LENGTH_SHORT).show()
            }
        })

        root.addView(Button(this).apply {
            text = "Share complete diagnostics text"
            setOnClickListener {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, currentDiagnostics)
                }, "Share diagnostics"))
            }
        })
        root.addView(Button(this).apply { text = "Close"; setOnClickListener { finish() } })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun buildDiagnostics(supplied: String): String {
        val coordinator = ShieldRuntimeHolder.peek()
        return buildString {
            appendLine("=== Pantheon diagnostics ===")
            appendLine((supplied.ifBlank { CrashRecorder.diagnosticsText(this@DiagnosticsActivity) }).take(64_000))
            appendLine("=== Engine lifecycle ===")
            appendLine(EngineDiagnosticsRegistry.snapshot().asText())
            appendLine("=== Structured self-test ===")
            appendLine(ShieldDiagnosticSelfTest.run(coordinator).asText())
            if (coordinator != null) {
                val system = coordinator.systemSnapshot()
                val root = system.root
                appendLine("=== Live Shield state ===")
                appendLine("SystemSnapshot=$system")
                appendLine("=== WebSocket capture health ===")
                appendLine("Frames=${root.websocketFrames}; sensitiveRedacted=${root.sensitiveWebsocketFrames}; lastAtMs=${root.lastWebsocketFrameAtMs}")
                appendLine("LastFrame=${root.lastWebsocketFrameBytes}B; direction=${root.lastWebsocketDirection.ifBlank { "unknown" }}; kind=${root.lastWebsocketPayloadKind.ifBlank { "unknown" }}")
                appendLine("LastHash=${root.lastWebsocketFrameHash.ifBlank { "withheld-or-unavailable" }}; hashComplete=${root.lastWebsocketHashComplete}")
            } else {
                appendLine("Live Shield state=not available in this process")
            }
        }
    }

    private fun numberField(label: String, value: String) = EditText(this).apply {
        hint = label
        setText(value)
        inputType = InputType.TYPE_CLASS_NUMBER
    }

    private fun decimalField(label: String, value: String) = EditText(this).apply {
        hint = label
        setText(value)
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
    }

    companion object {
        const val EXTRA_DIAGNOSTICS = "pantheon_diagnostics"
        private const val MAX_DIAGNOSTIC_CHARS = 128_000
    }
}
