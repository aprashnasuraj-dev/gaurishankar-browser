package com.gaurishankar.browser.kernel

import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationResolverTest {
    @Test fun rejectsJavascriptScheme() {
        assertTrue(NavigationResolver.resolve("javascript:alert(1)") is NavigationResolution.Rejected)
    }

    @Test fun hostInputIsHttpsFirst() {
        val result = NavigationResolver.resolve("example.com/path")
        assertTrue(result is NavigationResolution.Web && result.url == "https://example.com/path")
    }

    @Test fun customSchemeRequiresExternalBoundary() {
        assertTrue(NavigationResolver.resolve("mailto:user@example.com") is NavigationResolution.External)
    }
}
