package app.horizon.one

import org.junit.Assert.*
import org.junit.Test

class RequestContextTest {

    @Test fun hostsAndScopes() {
        assertEquals("shop.example.co.uk", siteName("HTTPS://SHOP.EXAMPLE.CO.UK.:443/path"))
        assertEquals("xn--e1afmkfd.xn--p1ai", siteName("пример.рф"))
        assertNull(siteName("https://legit.net@wrong.example/"))
        assertNull(siteName("file:///path"))
        val policy = Blocking(true, true, false, setOf("shop.example"))
        assertFalse(policy.active("shop.example", null))
        assertTrue(policy.active("cdn.shop.example", null))
        assertTrue(policy.active("notshop.example", null))
        assertFalse(policy.active("test.example", "test.example"))
    }

    @Test fun resourceHints() {
        assertEquals("subdocument", Resource.type("/index.js", "iframe", null))
        assertEquals("image", Resource.type("/img", null, "image/webp"))
        assertEquals("xmlhttprequest", Resource.type("/fetch", "empty", null))
        assertEquals("script", Resource.type("/app.js", null, "*/*"))
    }

    @Test fun noticesOnlyAcceptSimpleNames() {
        val data = Notices("###cookie-banner\n##.cookie-alert\n##.cookie-alert{}\nexample.org#@##cookie-banner")
        assertEquals("#cookie-banner,.cookie-alert", data.selectors)
        assertTrue("#cookie-banner" in data.excluded("sub.example.org"))
        assertEquals("", data.excluded("notexample.org"))
    }
}
