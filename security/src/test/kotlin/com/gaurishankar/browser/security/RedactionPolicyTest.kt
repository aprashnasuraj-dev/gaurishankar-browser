package com.gaurishankar.browser.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactionPolicyTest {
    @Test fun credentialsAreRedactedWithoutTouchingOrdinaryFields() {
        val redacted = RedactionPolicy.redactMap(
            mapOf(
                "Authorization" to "Bearer secret",
                "X-API-Key" to "secret",
                "account-refresh-token" to "secret",
                "session_id" to "secret",
                "title" to "Example",
            )
        )
        assertEquals("[REDACTED]", redacted["Authorization"])
        assertEquals("[REDACTED]", redacted["X-API-Key"])
        assertEquals("[REDACTED]", redacted["account-refresh-token"])
        assertEquals("[REDACTED]", redacted["session_id"])
        assertEquals("Example", redacted["title"])
    }

    @Test fun normalizesCommonFieldNamingConventions() {
        assertTrue(RedactionPolicy.shouldRedact("refresh-token"))
        assertTrue(RedactionPolicy.shouldRedact("Proxy Authorization"))
        assertTrue(RedactionPolicy.shouldRedact("customer.client_secret"))
        assertFalse(RedactionPolicy.shouldRedact("session_title"))
        assertFalse(RedactionPolicy.shouldRedact("authorization_note"))
    }
}
