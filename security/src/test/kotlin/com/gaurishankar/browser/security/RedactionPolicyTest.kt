package com.gaurishankar.browser.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactionPolicyTest {
    @Test fun credentialsAreRedactedWithoutTouchingOrdinaryFields() {
        val redacted = RedactionPolicy.redactMap(mapOf("Authorization" to "Bearer secret", "title" to "Example"))
        assertEquals("[REDACTED]", redacted["Authorization"])
        assertEquals("Example", redacted["title"])
        assertTrue(RedactionPolicy.shouldRedact("refresh_token"))
    }
}
