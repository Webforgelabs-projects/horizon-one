package app.horizon.one

import android.content.Intent
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

internal fun MainActivity.importBookmarks() {
    pick(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")) {
        val uri = it?.data ?: return@pick
        db({
            val page = requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                Jsoup.parse(Backup.readBounded(input).toString(Charsets.UTF_8))
            }
            val records = mutableListOf<Entry>()
            val folderByList = mutableMapOf<Element, Entry>()
            val roots = page.select("dl").filter { element -> element.parents().none { it.tagName() == "dl" } }.toSet()
            page.select("a[href]").forEach { element ->
                val url = Address.web(element.attr("href")) ?: return@forEach
                val nearest = element.parents().firstOrNull { it.tagName() == "dl" }
                val folder = if (nearest == null || nearest in roots) "" else folderByList.getOrPut(nearest) {
                    val names = sequenceOf(nearest).plus(nearest.parents().asSequence().filter { it.tagName() == "dl" })
                        .takeWhile { it !in roots }.take(16).mapNotNull { list ->
                            val peer = list.previousElementSibling()
                            when {
                                peer?.tagName() == "h3" -> peer.text()
                                else -> list.parent()?.children()?.firstOrNull { it.tagName() == "h3" }?.text()
                            }?.takeIf(String::isNotBlank)
                        }.toList().asReversed()
                    Entry(BOOKMARK_FOLDER, title = names.joinToString(" / ").take(4096).ifEmpty { b("Imported folder", "Импортированная папка") })
                        .also(records::add)
                }.id
                require(records.size < 100_000)
                records += Entry(BOOKMARK, folder = folder, title = element.text().take(4096).ifEmpty { url }, url = url)
            }
            store.putAll(records)
            records
        }) { records ->
            records.forEach { record -> list(record.kind).add(record) }
            notice(if (records.isEmpty()) b("No bookmarks found", "Закладки не найдены") else b("Bookmarks imported", "Закладки импортированы"))
            render()
        }
    }
}

private fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;")
    .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

internal fun MainActivity.exportBookmarks() {
    pick(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/html")
        .putExtra(Intent.EXTRA_TITLE, "Horizon-One-Bookmarks.html")) {
        val uri = it?.data ?: return@pick
        db({
            val folders = store.entries(BOOKMARK_FOLDER)
            val bookmarks = store.entries(BOOKMARK).groupBy(Entry::folder)
            requireNotNull(contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { writer ->
                writer.appendLine("<!DOCTYPE NETSCAPE-Bookmark-file-1>")
                writer.appendLine("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">")
                writer.appendLine("<TITLE>Bookmarks</TITLE><H1>Bookmarks</H1><DL><p>")
                fun records(folder: String) = bookmarks[folder].orEmpty().forEach {
                    writer.appendLine("<DT><A HREF=\"${escape(it.url)}\">${escape(it.title)}</A>")
                }
                records("")
                folders.forEach {
                    writer.appendLine("<DT><H3>${escape(it.title)}</H3><DL><p>")
                    records(it.id)
                    writer.appendLine("</DL><p>")
                }
                writer.appendLine("</DL><p>")
            }
        }) { notice(b("Bookmarks exported", "Закладки экспортированы")) }
    }
}
