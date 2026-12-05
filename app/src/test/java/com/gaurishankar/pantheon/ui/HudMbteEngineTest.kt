package com.gaurishankar.pantheon.ui

import org.junit.Assert.assertTrue
import org.junit.Test

class HudMbteEngineTest {
    @Test fun deterministicModelPasses() {
        val report = HudMbteEngine.run(2_000)
        assertTrue(report.summary(), report.passed)
        assertTrue(report.cases >= 8_000)
        assertTrue(report.failures.isEmpty())
    }
}
