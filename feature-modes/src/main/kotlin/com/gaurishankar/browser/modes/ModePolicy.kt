package com.gaurishankar.browser.modes

import com.gaurishankar.browser.model.AutoplayPolicy
import com.gaurishankar.browser.model.LoadMode
import com.gaurishankar.browser.model.SitePolicy
import com.gaurishankar.browser.model.SnapshotPolicy

data class NetworkContext(
    val metered: Boolean,
    val dataSaverEnabled: Boolean,
    val validated: Boolean,
    val estimatedDownKbps: Int? = null,
)

data class EffectivePolicy(
    val mode: LoadMode,
    val blockTrackers: Boolean,
    val autoplayAllowed: Boolean,
    val allowSnapshots: Boolean,
    val preferReaderExtraction: Boolean,
    val deferHeavyMedia: Boolean,
)

data class PolicyReceipt(
    val id: String,
    val origin: String,
    val previousMode: LoadMode,
    val effectiveMode: LoadMode,
    val reason: String,
    val decidedAtEpochMs: Long,
    val metered: Boolean,
)

object ModePolicyEngine {
    fun resolve(globalMode: LoadMode, network: NetworkContext, site: SitePolicy?): EffectivePolicy {
        val constrained = constrain(globalMode, network)
        val effective = site?.modeOverride ?: constrained
        return EffectivePolicy(
            mode = effective,
            blockTrackers = site?.trackerException != true,
            autoplayAllowed = site?.autoplayPolicy == AutoplayPolicy.ALLOW && effective == LoadMode.FULL,
            allowSnapshots = site == null || site.snapshotPolicy == SnapshotPolicy.ALLOW,
            preferReaderExtraction = effective == LoadMode.TEXT,
            deferHeavyMedia = effective == LoadMode.BALANCED || effective == LoadMode.LITE || effective == LoadMode.TEXT,
        )
    }

    fun reason(globalMode: LoadMode, network: NetworkContext, site: SitePolicy?): String = when {
        site?.modeOverride != null -> "site override"
        network.dataSaverEnabled && rank(globalMode) < rank(LoadMode.BALANCED) -> "system data saver"
        network.metered && network.estimatedDownKbps != null && network.estimatedDownKbps < 250 && rank(globalMode) < rank(LoadMode.LITE) -> "metered slow link"
        else -> "global default"
    }

    private fun constrain(globalMode: LoadMode, network: NetworkContext): LoadMode {
        var mode = globalMode
        if (network.dataSaverEnabled && rank(mode) < rank(LoadMode.BALANCED)) mode = LoadMode.BALANCED
        if (network.metered && network.estimatedDownKbps != null && network.estimatedDownKbps < 250 && rank(mode) < rank(LoadMode.LITE)) {
            mode = LoadMode.LITE
        }
        return mode
    }

    private fun rank(mode: LoadMode): Int = when (mode) {
        LoadMode.FULL -> 0
        LoadMode.BALANCED -> 1
        LoadMode.LITE -> 2
        LoadMode.TEXT -> 3
    }
}
