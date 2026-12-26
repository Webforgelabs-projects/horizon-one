package app.horizon.one
import org.junit.Test
import java.nio.charset.Charset
class BookmarkHtmlTest {
 private fun read(b:ByteArray, entries:List<Entry> = emptyList())=BookmarkHtml.read(b,entries.filter {it.kind==BOOKMARK_FOLDER},entries.filter {it.kind==BOOKMARK},"Imported")
 private fun write(e:List<Entry>)=BookmarkHtml.write(e.filter {it.kind==BOOKMARK_FOLDER},e.filter {it.kind==BOOKMARK})
 private val html="""<!DOCTYPE NETSCAPE-Bookmark-file-1>
 <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
 <DL><p><DT><H3>Привет &amp; мир</H3>
 <DL><p><DT><H3>内 / 例</H3><DL><p>
 <DT><A HREF="https://example.com/?x=1&amp;y=%26#z">Тест &#x1F525; &amp;lt; &quot; &amp; &lt; &gt; &#39; — 東京</A>
 </DL><p></DL><p><DT><H3>Empty</H3><DL><p></DL><p>
 <DT><A HREF="javascript:alert(1)">Unsafe</A></DL>"""
 @Test fun htmlRoundTrip(){
 val entries=read(html.toByteArray())
 check(entries.size==4){entries.toString()}
 check(entries[2].title=="Тест 🔥 &lt; \" & < > ' — 東京"){entries.toString()}
 check(entries[2].url=="https://example.com/?x=1&y=%26#z")
 check(entries[1].title=="Привет & мир / 内 / 例" && entries[2].folder==entries[1].id)
 val bytes=write(entries)
 check(write(read(bytes)).contentEquals(bytes))
 check(read(bytes,entries).isEmpty())
 for(c in listOf("UTF-16","UTF-16LE","UTF-16BE","UTF-8"))
 check(write(read(("\uFEFF"+html).toByteArray(Charset.forName(c)))).contentEquals(bytes))
 }
 @Test fun legacy(){
 for ((c,t) in listOf("windows-1251" to "Привет","windows-1252" to "Café — voilà","Shift_JIS" to "東京","KOI8-R" to "Книга")){
 for(meta in listOf("<meta charset='$c'>","<META HTTP-EQUIV='Content-Type' CONTENT='text/html; charset=$c'>")){
 val e=read((meta+"<DL><DT><A HREF='https://example.org'>"+t+"</A></DL>").toByteArray(Charset.forName(c)))
 check(e.single().title==t)
 }}
 check(runCatching { read(html.toByteArray()+0x80.toByte()) }.isFailure)
 check(read("garbage".toByteArray()).isEmpty())
 }
}
