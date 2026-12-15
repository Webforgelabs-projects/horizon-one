package app.horizon.one

import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

class HomeUpdateTest {
    @Test fun fixedTemplatesIgnoreStoredVisibility() {
        assertEquals(HomeLayout(true, true, true, true), HomeTemplate.CLASSIC.layout { _, _ -> "false" })
        assertEquals(HomeLayout(false, false, false, false), HomeTemplate.MINIMAL.layout { _, _ -> "true" })
    }

    @Test fun customVisibilityIsIndependent() {
        val options = listOf("name", "slogan", "shortcuts", "folders")
        for (mask in 0..15) {
            val flags = options.indices.map { mask and (1 shl it) != 0 }
            val saved = options.indices.associate { "home.custom." + options[it] to flags[it].toString() }
            val expected = HomeLayout(flags[0], flags[1], flags[2], flags[3])
            assertEquals(expected, HomeTemplate.CUSTOM.layout { key, _ -> saved.getValue(key) })
        }
    }

    @Test fun shortcutsPreservePathAndQuery() {
        assertEquals(shortcutKey("https://Example.org"), shortcutKey("https://example.org/"))
        assertNotEquals(shortcutKey("https://example.org/A"), shortcutKey("https://example.org/a"))
        assertNotEquals(shortcutKey("https://example.org/?q=a"), shortcutKey("https://example.org/?q=b"))
    }

    @Test fun mobileListAndTruncation() {
        val title = "AdGuard Mobile Ads filter"
        val body = "! Title: $title\n" + "||ads.example.org^\n".repeat(24000) + "!"
        val header = "![Adblock Plus 2.0]\n"
        val digest = MessageDigest.getInstance("MD5").digest((header + body).toByteArray())
        val checksum = Base64.getEncoder().withoutPadding().encodeToString(digest)
        val data = (header + "! Checksum: $checksum\n" + body).replace("\n", "\r\n")
        assertEquals(data, Filters.validate(title, data))
        assertTrue(runCatching { Filters.validate(title, data.dropLast(30)) }.isFailure)
        assertTrue(runCatching { Filters.validate(title, "<html>") }.isFailure)
    }
}
