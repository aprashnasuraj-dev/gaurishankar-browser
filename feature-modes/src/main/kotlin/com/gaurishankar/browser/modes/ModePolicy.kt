package com.gaurishankar.browser.modes

import com.gaurishankar.browser.model.LoadMode
import com.gaurishankar.browser.model.SitePolicy

data class NetworkContext(
    val metered: Boolean,
    val dataSaverEnabled: Boolean,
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
    val origin: String,
    val previousMode: LoadMode,
    val effectiveMode: LoadMode,
    val reason: String,
    val decidedAtEpochMs: Long,
)

object ModePolicyEngine {
    fun resolve(globalMode: LoadMode, network: NetworkContext, site: SitePolicy?): EffectivePolicy {
        val siteMode = site?.modeOverride
        val networkMode = when {
            network.dataSaverEnabled && globalMode == LoadMode.FULL -> LoadMode.BALANCED
            network.metered && network.estimatedDownKbps != null && network.estimatedDownKbps < 250 -> LoadMode.LITE
            else -> globalMode
        }
        val effective = siteMode ?: networkMode
        return when (effective) {
            LoadMode.FULL -> EffectivePolicy(effective, blockTrackers = true, autoplayAllowed = site?.autoplayAllowed == true, allowSnapshots = site?.snapshotAllowed != false, preferReaderExtraction = false, deferHeavyMedia = false)
            LoadMode.BALANCED -> EffectivePolicy(effective, blockTrackers = true, autoplayAllowed = false, allowSnapshots = site?.snapshotAllowed != false, preferReaderExtraction = false, deferHeavyMedia = true)
            LoadMode.LITE -> EffectivePolicy(effective, blockTrackers = true, autoplayAllowed = false, allowSnapshots = site?.snapshotAllowed != false, preferReaderExtraction = false, deferHeavyMedia = true)
            LoadMode.TEXT -> EffectivePolicy(effective, blockTrackers = true, autoplayAllowed = false, allowSnapshots = site?.snapshotAllowed != false, preferReaderExtraction = true, deferHeavyMedia = true)
        }
    }

    fun receipt(origin: String, previous: LoadMode, effective: LoadMode, reason: String, now: Long): PolicyReceipt =
        PolicyReceipt(origin, previous, effective, reason, now)
}
