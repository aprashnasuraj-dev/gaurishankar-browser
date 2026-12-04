package com.gaurishankar.browser.modes

import com.gaurishankar.browser.model.LoadMode
import org.junit.Assert.assertEquals
import org.junit.Test

class ModePolicyTest {
    @Test fun slowMeteredNetworkNeverLightensGlobalPolicy() {
        val network = NetworkContext(metered = true, dataSaverEnabled = false, validated = true, estimatedDownKbps = 120)
        assertEquals(LoadMode.LITE, ModePolicyEngine.resolve(LoadMode.FULL, network, null).mode)
        assertEquals(LoadMode.TEXT, ModePolicyEngine.resolve(LoadMode.TEXT, network, null).mode)
    }
}
