package app.horizon.one

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadOriginTest {
    @Test fun matchesNormalizedHttpsOrigin() {
        assertTrue(mayForwardCookies("https://Example.org/path", "https://example.org:443/download", "firstParty"))
    }

    @Test fun rejectsCrossOriginOrCleartext() {
        assertFalse(mayForwardCookies("https://example.org", "https://cdn.example.org/file", "firstParty"))
        assertFalse(mayForwardCookies("https://example.org", "https://example.org:444/file", "firstParty"))
        assertFalse(mayForwardCookies("http://example.org", "http://example.org/file", "firstParty"))
    }

    @Test fun rejectsBlockedCookiesAndInvalidEndpoints() {
        assertFalse(mayForwardCookies("https://example.org", "https://example.org/file", "block"))
        assertFalse(mayForwardCookies("https://example.org", "blob:https://example.org/random", "firstParty"))
        assertFalse(mayForwardCookies("https://example.org", "https://example.org@other.example/file", "firstParty"))
    }
}
