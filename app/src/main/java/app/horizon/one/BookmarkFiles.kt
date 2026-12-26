package app.horizon.one

import android.content.Intent
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.util.ArrayDeque

internal fun MainActivity.importBookmarks() {
    pick(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")) {
        val uri = it?.data ?: return@pick
        db({
            val records = requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                BookmarkHtml.read(Backup.readBounded(input), store.entries(BOOKMARK_FOLDER),
                    store.entries(BOOKMARK), b("Imported folder", "Импортированная папка"))
            }
            store.putAll(records)
            records
        }) { records ->
            records.forEach { record -> list(record.kind).add(record) }
            notice(if (records.isEmpty()) b("No new bookmarks found", "Новых закладок нет") else b("Bookmarks imported", "Закладки импортированы"))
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
            val html = BookmarkHtml.write(folders,store.entries(BOOKMARK))
            requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(html) }
        }) { notice(b("Bookmarks exported", "Закладки экспортированы")) }
    }
}

internal object BookmarkHtml {
    private val charset = Regex("""(?i)\bcharset\s*=\s*["']?\s*([a-z0-9_.:-]+)""")
    private fun decode(bytes: ByteArray): String {
        fun starts(vararg values:Int) = values.indices.all { (bytes.getOrNull(it)?.toInt()?.and(255)) == values[it] }
        fun strict(cs:Charset, skip:Int=0) = cs.newDecoder().decode(ByteBuffer.wrap(bytes,skip,bytes.size-skip)).toString()
        when {
            starts(239,187,191) -> return strict(Charsets.UTF_8,3)
            starts(255,254) -> return strict(Charsets.UTF_16LE,2)
            starts(254,255) -> return strict(Charsets.UTF_16BE,2)
            starts(60,0) -> return strict(Charsets.UTF_16LE)
            starts(0,60) -> return strict(Charsets.UTF_16BE)
        }
        // Decode a bounded prefix as single bytes only to locate ASCII metadata.
        // No replacement characters or repeated entity decoding in the actual data.
        val head = Jsoup.parse(String(bytes,0,minOf(16384,bytes.size),Charsets.ISO_8859_1))
        val label = head.select("meta").firstNotNullOfOrNull {
            it.attr("charset").trim().ifEmpty {
                charset.find(it.attr("content"))?.groupValues?.get(1).orEmpty()
            }.takeIf(String::isNotEmpty)
        }?.lowercase()
        val cs = when(label) {
            null,"utf8","utf-8" -> Charsets.UTF_8
            "iso-8859-1","latin1","us-ascii" -> Charset.forName("windows-1252")
            "cp1251" -> Charset.forName("windows-1251")
            else -> Charset.forName(label)
        }
        return strict(cs)
    }

    // Keep the browser's flat folder picker. Parent IDs preserve the export tree.
    fun read(bytes:ByteArray, folders:List<Entry>, links:List<Entry>, fallback:String):List<Entry> {
        val html = decode(bytes).removePrefix("\uFEFF")
        require('\u0000' !in html)
        val page = Jsoup.parse(html)
        val added = mutableListOf<Entry>()
        val existing = folders.groupBy { it.extra to it.title }.mapValues { ArrayDeque(it.value) }
        val counts = links.groupingBy { Triple(it.folder,it.url,it.title) }.eachCount().toMutableMap()
        val lists = mutableMapOf<Element, Entry>()
        var position = maxOf(System.currentTimeMillis(), (folders + links).maxOfOrNull { it.order } ?: 0)
        fun next():Long { require(added.size < 100_000 && position < Long.MAX_VALUE);return ++position }
        fun Element.titleText() = wholeText().trim().also { require(it.length <= 4096) }
        for (node in page.select("dl, a[href]")) {
            val parents = node.parents()
            require(parents.size <= 256)
            val parent = parents.firstNotNullOfOrNull { lists[it] }
            if (node.tagName() == "dl") {
                val h = node.previousElementSibling()?.takeIf { it.tagName()=="h3" }
                    ?: node.parent()?.takeIf { it.tagName()=="dd" }?.previousElementSibling()?.selectFirst("h3")
                    ?: continue
                val name = h.titleText().ifEmpty { fallback }
                require(parents.count { it.tagName()=="dl" } <= 96)
                val title = if(parent==null) name else parent.title+" / "+name
                require(title.length <= 4096)
                val key = parent?.let { "parent:"+it.id }.orEmpty()
                lists[node] = existing[key to title]?.pollFirst()
                    ?: Entry(BOOKMARK_FOLDER,title=title,extra=key,order=next()).also(added::add)
            } else {
                val url = Address.web(node.attr("href").trim()) ?: continue
                require(url.length <= 32768)
                val title = node.titleText().ifEmpty { url.take(4096) }
                val folder = parent?.id.orEmpty()
                val key = Triple(folder,url,title)
                val copies = counts[key] ?: 0
                if (copies>0) counts[key]=copies-1
                else added += Entry(BOOKMARK,folder=folder,title=title,url=url,order=next())
            }
        }
        return added
    }

    fun write(folders:List<Entry>, links:List<Entry>):ByteArray {
        val byId=folders.associateBy(Entry::id)
        val children=folders.groupBy { byId[it.extra.removePrefix("parent:")]?.id.orEmpty() }
        val records=links.groupBy { byId[it.folder]?.id.orEmpty() }
        val output=Backup.boundedOutput()
        output.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.appendLine("<!DOCTYPE NETSCAPE-Bookmark-file-1>")
            writer.appendLine("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">")
            writer.appendLine("<TITLE>Bookmarks</TITLE><H1>Bookmarks</H1>")
            var seen=0
            fun emit(parent:String,depth:Int) {
                require(depth<=96)
                writer.appendLine("<DL><p>")
                for(item in (records[parent].orEmpty()+children[parent].orEmpty()).sortedBy { it.order }) {
                    if(item.kind==BOOKMARK) {
                        writer.appendLine("<DT><A HREF=\"${escape(item.url)}\">${escape(item.title)}</A>")
                    } else {
                        val title=byId[parent]?.let { item.title.removePrefix(it.title+" / ") } ?: item.title
                        writer.appendLine("<DT><H3>${escape(title)}</H3>")
                        seen++
                        emit(item.id,depth+1)
                    }
                }
                writer.appendLine("</DL><p>")
            }
            emit("",0)
            require(seen==folders.size)
        }
        return output.toByteArray()
    }
}
