package com.gaurishankar.browser.webext

import org.junit.Assert.assertTrue
import org.junit.Test

class WebExtensionProtocolTest {
    @Test fun rejectsNavigationIdentityMismatch() {
        val envelope = WebExtensionEnvelope(
            1, WebExtensionMessageType.RESOURCE_TIMING, "tab-a", "nav-a", mapOf("resourceCount" to 1)
        )
        assertTrue(WebExtensionProtocol.validate(envelope, "tab-b", "nav-a") is ValidationResult.Invalid)
    }
}
