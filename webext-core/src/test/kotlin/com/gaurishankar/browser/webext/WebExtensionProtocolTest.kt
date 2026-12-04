package com.gaurishankar.browser.webext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebExtensionProtocolTest {
    @Test fun rejectsNavigationIdentityMismatch() {
        val envelope = WebExtensionEnvelope(
            1, WebExtensionMessageType.RESOURCE_TIMING, "tab-a", "nav-a", mapOf("resourceCount" to 1)
        )
        assertTrue(WebExtensionProtocol.validate(envelope, "tab-b", "nav-a") is ValidationResult.Invalid)
    }

    @Test fun rejectsOversizedIdentity() {
        val oversized = "x".repeat(WebExtensionProtocol.MAX_ID_CHARS + 1)
        val envelope = WebExtensionEnvelope(
            1, WebExtensionMessageType.RESOURCE_TIMING, oversized, "nav-a", mapOf("resourceCount" to 1)
        )
        assertTrue(WebExtensionProtocol.validate(envelope, oversized, "nav-a") is ValidationResult.Invalid)
    }

    @Test fun timingRequiresIntegralNavigationDuration() {
        val missing = WebExtensionEnvelope(
            1, WebExtensionMessageType.NAVIGATION_TIMING, "tab", "nav", emptyMap()
        )
        val fractional = missing.copy(payload = mapOf("navigationMs" to 1.5))
        assertTrue(WebExtensionProtocol.validate(missing, "tab", "nav") is ValidationResult.Invalid)
        assertTrue(WebExtensionProtocol.validate(fractional, "tab", "nav") is ValidationResult.Invalid)
    }

    @Test fun rejectsTtfbBeyondNavigationWindow() {
        val envelope = WebExtensionEnvelope(
            1,
            WebExtensionMessageType.NAVIGATION_TIMING,
            "tab",
            "nav",
            mapOf("navigationMs" to 100L, "ttfbMs" to 101L),
        )
        assertTrue(WebExtensionProtocol.validate(envelope, "tab", "nav") is ValidationResult.Invalid)
    }

    @Test fun resourceCountCannotOverflowThroughNarrowing() {
        val envelope = WebExtensionEnvelope(
            1,
            WebExtensionMessageType.RESOURCE_TIMING,
            "tab",
            "nav",
            mapOf("resourceCount" to (Int.MAX_VALUE.toLong() + 1L)),
        )
        assertTrue(WebExtensionProtocol.validate(envelope, "tab", "nav") is ValidationResult.Invalid)
    }

    @Test fun exactLongConversionRejectsNonFiniteAndFractionalValues() {
        assertEquals(null, Double.NaN.toExactLongOrNull())
        assertEquals(null, Double.POSITIVE_INFINITY.toExactLongOrNull())
        assertEquals(null, 1.25.toExactLongOrNull())
        assertEquals(null, 9.223372036854776E18.toExactLongOrNull())
        assertEquals(42L, 42.0.toExactLongOrNull())
    }

    @Test fun rejectsUnexpectedPayloadFields() {
        val envelope = WebExtensionEnvelope(
            1,
            WebExtensionMessageType.SELECTION,
            "tab",
            "nav",
            mapOf("text" to "selected", "command" to "navigate"),
        )
        assertTrue(WebExtensionProtocol.validate(envelope, "tab", "nav") is ValidationResult.Invalid)
    }
}
