package com.gaurishankar.browser.testsites

data class TestSiteFixture(
    val id: String,
    val relativePath: String,
    val expectedCapabilities: Set<String>,
    val deterministic: Boolean = true,
)
