package app.horizon.one

import org.junit.Assert.*
import org.junit.Test

class InteractionTest {
    @Test fun desktopUsesProviderVersionWithoutAndroidOrMobileTokens() {
        val base = "Mozilla/5.0 (Linux; Android 10; K; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/145.0.0.0 Mobile Safari/537.36"
        val desktop = desktopAgent(base)
        assertEquals(desktop, desktopAgent(base.replace(" Mobile", "")))
        assertTrue(desktop.contains("Chrome/145.0.0.0"))
        assertTrue(desktop.contains("X11; Linux x86_64"))
        assertFalse(listOf("Android", "Mobile", "wv", "Version/").any(desktop::contains))
    }

    @Test fun consecutiveMovesKeepTheBarAndMenuComplete() {
        for (scope in LayoutScope.entries) {
            var keys = scope.defaults
            repeat(500) { i ->
                val source = keys[i % keys.size]
                val target = scope.available[(i * 7 + 3) % scope.available.size]
                val next = scope.swap(keys, source, target)
                val menu = scope.available - next.toSet()
                assertEquals(scope.defaults.size, next.size)
                assertTrue("tabs" in next)
                assertEquals(scope.available.size, (next + menu).distinct().size)
                assertEquals(next, scope.decode(next.joinToString(",")))
                keys = next
            }
        }
    }

    @Test fun invalidLayoutsFallBackToOriginal() {
        for (scope in LayoutScope.entries) {
            val keys = scope.defaults
            for (invalid in listOf("", "tabs", keys.joinToString(",") + ",unknown",
                keys.joinToString(",").replace("tabs", "history"),
                keys.joinToString(",").replace("new", "tabs"),
                keys.joinToString(",").replace("new", "more"))) {
                assertEquals(keys, scope.decode(invalid))
            }
        }
    }

    @Test fun allExchangesCanBeReversed() {
        for (scope in LayoutScope.entries) {
            val keys = scope.defaults
            for (a in keys) for (b in scope.available) {
                val result = scope.swap(keys, a, b)
                assertEquals(keys.size, result.distinct().size)
                assertTrue("tabs" in result)
                assertEquals(result, scope.decode(result.joinToString(",")))
                assertEquals(keys, scope.swap(result, b, a))
                if (a != "tabs" || b in keys) assertEquals(b, result[keys.indexOf(a)])
            }
        }
    }

    private fun tabs(size: Int) = List(size) {
        Entry(TAB, id = it.toString(), order = it.toLong(), url = "https://example.org/$it")
    }

    private fun moved(items: List<Entry>, from: String, folder: String, target: String?): List<Entry> {
        val changes = tabChanges(items, from, folder, target).associateBy(Entry::id)
        val result = items.map { changes[it.id] ?: it }
        assertEquals(items.map { it.id to it.url }, result.map { it.id to it.url })
        return result.sortedBy(Entry::order)
    }

    @Test fun longMovesAndAdjacentSwaps() {
        val items = tabs(1000)
        val first = moved(items, "999", "", "0")
        assertEquals("999", first.first().id)
        assertEquals(items, moved(first, "999", "", "998"))
        assertEquals(listOf("1","0","2"), moved(items,"0","","1").take(3).map(Entry::id))
        assertTrue(tabChanges(items, "0", "", "missing").isEmpty())
        assertTrue(tabChanges(items, "0", "", "0").isEmpty())
    }

    @Test fun folderTransfersPreserveMembershipAndStableOrdering() {
        val a = moved(tabs(6), "3", "a", null)
        val b = moved(a, "4", "a", null)
        val c = moved(b, "4", "a", "3")
        assertEquals(listOf("3", "4"), c.filter { it.folder == "a" }.map(Entry::id))
        val d = moved(c, "3", "b", null)
        assertEquals("b", d.single { it.id == "3" }.folder)
        val e = moved(d, "3", "", "2")
        assertEquals(listOf("0", "1", "3", "2", "5"), e.filter { it.folder.isEmpty() }.map(Entry::id))
        assertEquals("4", e.single { it.folder == "a" }.id)
    }
}
