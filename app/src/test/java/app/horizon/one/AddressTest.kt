package app.horizon.one

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressTest {
    @Test fun suggestionFilterRejectsSensitiveInput() {
        for (input in listOf("user@example.org", "https://example.org/", "127.0.0.1", "localhost", "123456", "a", "q=secret")) {
            assertFalse(input, Address.suggestible(input))
        }
        assertTrue(Address.suggestible("лёгкий браузер"))
        assertTrue(Address.suggestible("android 16"))
    }

    @Test fun domainsAndLocalAddressesOpenDirectly() {
        val examples = mapOf(
            "example.org" to "https://example.org",
            "example.org/docs?q=1" to "https://example.org/docs?q=1",
            "localhost:3000/api" to "https://localhost:3000/api",
            "http://127.0.0.1:8080/" to "http://127.0.0.1:8080/",
            "[::1]:5000" to "https://[::1]:5000",
            "пример.рф/страница" to "https://xn--e1afmkfd.xn--p1ai/%D1%81%D1%82%D1%80%D0%B0%D0%BD%D0%B8%D1%86%D0%B0"
        )
        examples.forEach { (input, expected) -> assertEquals(input, expected, Address.resolve(input, "Google", "")) }
    }

    @Test fun searchEnginesReceiveAnEncodedQuery() {
        for ((name, template) in Address.engines) {
            val expected = template.replace("{query}", "%D1%82%D0%B5%D1%81%D1%82+%26+%2B")
            assertEquals(name, expected, Address.resolve("тест & +", name, ""))
        }
        val custom = "https://example.org/search?q={query}"
        assertEquals("https://example.org/search?q=a+b", Address.resolve("a b", "custom", custom))
    }

    @Test fun schemeAndAuthorityValidation() {
        listOf("javascript:alert(1)", "file:///sdcard/test", "data:text/plain,secret", "intent://target",
            "https://user:password@example.org", "https://example.org:65536", "https://example.org\\@invalid.org")
            .forEach { assertNull(it, Address.resolve(it, "Google", "")) }
        assertFalse(Address.template("http://example.org?q={query}"))
        assertFalse(Address.template("https://{query}.example.org/"))
        assertFalse(Address.template("https://example.org/#{query}"))
        assertFalse(Address.template("https://example.org/?one={query}&two={query}"))
        assertTrue(Address.template("https://example.org/search?q={query}"))
    }
}
