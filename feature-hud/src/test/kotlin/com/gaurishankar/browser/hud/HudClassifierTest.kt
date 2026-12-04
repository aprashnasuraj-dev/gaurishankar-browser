package com.gaurishankar.browser.hud

import com.gaurishankar.browser.model.Confidence
import com.gaurishankar.browser.model.SlowCause
import org.junit.Assert.assertEquals
import org.junit.Test

class HudClassifierTest {
    @Test fun retriesWinWithHighConfidence() {
        val result = HudClassifier.classify(HudSignals(navigationMs = 2_000, retryBurst = 3))
        assertEquals(SlowCause.NETWORK, result.cause)
        assertEquals(Confidence.HIGH, result.confidence)
    }

    @Test fun ttfbDominanceIsServer() {
        val result = HudClassifier.classify(HudSignals(navigationMs = 1_000, ttfbMs = 700))
        assertEquals(SlowCause.SERVER, result.cause)
    }
}
