package com.gaurishankar.pantheon

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.gaurishankar.pantheon.proofcore.ProofBundle
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.concurrent.Executors

object IncidentExporter {
    fun export(context: Context, coordinator: ShieldCoordinator, callback: (Result<File>) -> Unit) {
        coordinator.createSignedProofCheckpoint { checkpointResult ->
            EXPORT_EXECUTOR.execute {
                val result = checkpointResult.mapCatching { export ->
                    val directory = File(context.cacheDir, "pantheon_exports").apply { mkdirs() }
                val proofFile = File(directory, "proofcore_${System.currentTimeMillis()}.zip")
                ProofBundle.write(proofFile.toPath(), export.entries, export.signedCheckpoint, export.coverageManifest)
                val incident = File(directory, "Pantheon_Incident_${System.currentTimeMillis()}.zip")
                ZipOutputStream(incident.outputStream().buffered()).use { zip ->
                    zip.addText("diagnostics.txt", CrashRecorder.diagnosticsText(context))
                    zip.addText("engine_diagnostics.txt", EngineDiagnosticsRegistry.snapshot().asText())
                    zip.addText("shield_self_test.txt", ShieldDiagnosticSelfTest.run(coordinator).asText())
                    val system = coordinator.systemSnapshot()
                    val adaptiveExport = ProviderAdaptiveExport.from(system.root)
                    zip.addText("provider_adaptive_diagnostics.txt", adaptiveExport.asText())
                    zip.addText("shield_snapshot.txt", buildString {
                        appendLine("Package=${context.packageName}")
                        appendLine("SnapshotConsistent=${system.consistent}")
                        appendLine("SnapshotRevision=${system.revision}")
                        appendLine("ShieldState=${system.root}")
                        appendLine("Ingress=${system.ingress}")
                        appendLine("EvidenceBus=${system.evidenceBus}")
                        appendLine("ProofCore=${system.proofCore}")
                        appendLine("UserProtection=${system.protection}")
                        appendLine("Operational=${system.operational}")
                        appendLine("Circuits=${system.circuits}")
                    })
                    zip.putNextEntry(ZipEntry("proofcore_bundle.zip"))
                    proofFile.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                    zip.addText("README.txt", "Sanitized Pantheon incident export. Raw cookies, credentials and full response bodies are not included.\n")
                }
                    proofFile.delete()
                    incident
                }
                callback(result)
            }
        }
    }

    fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Share Pantheon incident"))
    }

    private fun ZipOutputStream.addText(name: String, value: String) {
        putNextEntry(ZipEntry(name)); write(value.toByteArray(Charsets.UTF_8)); closeEntry()
    }

    private val EXPORT_EXECUTOR = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Pantheon-IncidentExport").apply { isDaemon = true }
    }
}
