package com.gaurishankar.browser.modes

import com.gaurishankar.browser.model.LoadMode
import com.gaurishankar.browser.model.SitePolicy
import com.gaurishankar.browser.model.SnapshotPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class ModePolicyTest {
    @Test fun slowMeteredNetworkNeverLightensGlobalPolicy() {
        val network = NetworkContext(metered = true, dataSaverEnabled = false, validated = true, estimatedDownKbps = 120)
        assertEquals(LoadMode.LITE, ModePolicyEngine.resolve(LoadMode.FULL, network, null).mode)
        assertEquals(LoadMode.TEXT, ModePolicyEngine.resolve(LoadMode.TEXT, network, null).mode)
    }

    @Test fun snapshotAskFailsClosedUntilExplicitConsent() {
        val network = NetworkContext(metered = false, dataSaverEnabled = false, validated = true)
        val ask = SitePolicy(origin = "https://example.test", snapshotPolicy = SnapshotPolicy.ASK)
        val allow = ask.copy(snapshotPolicy = SnapshotPolicy.ALLOW)
        assertEquals(false, ModePolicyEngine.resolve(LoadMode.BALANCED, network, ask).allowSnapshots)
        assertEquals(true, ModePolicyEngine.resolve(LoadMode.BALANCED, network, allow).allowSnapshots)
    }
}
