package app.horizon.one

import android.content.*
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.webkit.*
import android.view.View
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.UUID

private const val ARCHIVE = "offline"

private fun Context.archive(id: String) = File(noBackupFilesDir,"pages/$id.mht")

class ArchiveProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = "multipart/related"
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val id = requireNotNull(uri.lastPathSegment)
        require(mode=="r" && UUID.fromString(id).toString()==id)
        return ParcelFileDescriptor.open(requireNotNull(context).archive(id), ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): android.database.Cursor? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
}

private val writing = java.util.concurrent.ConcurrentHashMap<String,String>()

internal fun completeArchive(file: File): Boolean = runCatching {
    java.io.RandomAccessFile(file,"r").use { input ->
        val head = ByteArray(minOf(input.length(),8192).toInt())
        input.readFully(head)
        val header = String(head,Charsets.ISO_8859_1)
        val boundary = Regex("(?i)boundary\\s*=\\s*\"?([^\"\\s;]+)").find(header)?.groupValues?.get(1)
            ?: return false
        input.seek((input.length()-512).coerceAtLeast(0))
        val tail = ByteArray((input.length()-input.filePointer).toInt())
        input.readFully(tail)
        header.contains("multipart/related",true) &&
            String(tail,Charsets.ISO_8859_1).trimEnd().endsWith("\n--$boundary--")
    }
}.getOrDefault(false)

// Runs on the same serial database executor as save and delete.
internal fun MainActivity.archiveIndex(): List<Entry> {
    val entries = store.entries(ARCHIVE).sortedByDescending { it.order }
    val stale = mutableSetOf<String>()
    for (copies in entries.groupBy { it.url }.values) {
        val best = copies.firstOrNull { copy ->
            val f = archive(copy.id)
            f.isFile && f.length()>0 && (copies.size == 1 || completeArchive(f))
        }
        if (best != null) stale += copies.filterNot { it.id == best.id }.map { it.id }
        else stale += copies.filterNot { archive(it.id).exists() }.map { it.id }
    }
    if (stale.isNotEmpty()) store.replaceEntries(stale)
    val keep = entries.filterNot { it.id in stale }
    val ids = keep.mapTo(hashSetOf()) { it.id }
    File(noBackupFilesDir,"pages").listFiles()?.forEach { file ->
        if (file.extension=="mht" && file.nameWithoutExtension !in ids && !writing.containsValue(file.nameWithoutExtension))
            file.delete()
    }
    return keep
}

internal fun MainActivity.saveOffline(page: Page) {
    if (page.private || page.crashed || browser.visible !== page) return
    val url = page.session.url?.let(Address::web) ?: return
    val item = Entry(ARCHIVE,title=pageLabel(page.session.title.orEmpty(),url).take(512),url=url)
    if (page.id in saving || writing.putIfAbsent(url,item.id)!=null) return
    saving.add(page.id)
    val file = archive(item.id)
    val stamp = page.documentId
    val once = java.util.concurrent.atomic.AtomicBoolean()
    fun finished(path: String?) {
        if (!once.compareAndSet(false,true)) return
        db({
            try {
                require(path==file.path && completeArchive(file))
                val previous = store.entries(ARCHIVE).filter { it.url == url }.map { it.id }
                store.replaceEntries(previous,item.copy(extra=file.length().toString()))
                previous.forEach { runCatching { archive(it).delete() } }
                previous.isNotEmpty()
            } catch (_: Exception) {
                file.delete()
                null
            } finally { writing.remove(url,item.id) }
        }) { updated ->
            saving.remove(page.id)
            if(screen==ARCHIVE) { selected.clear(); selecting=false; render() }
            notice(when(updated) {
                true -> b("Offline page updated","Офлайн-страница обновлена")
                false -> b("Saved offline","Сохранено офлайн")
                null -> b("Couldn't save page","Не удалось сохранить страницу")
            })
        }
    }
    disk {
        val ready = runCatching { file.parentFile!!.let { it.isDirectory || it.mkdirs() } }.getOrDefault(false)
        runOnUiThread {
            if(!ready || isDestroyed || browser.visible !== page || page.documentId!=stamp || page.crashed || page.session.url?.let(Address::web)!=url) finished(null)
            else runCatching { page.session.saveWebArchive(file.path,false) { finished(it) } }.onFailure { finished(null) }
        }
    }
}

internal fun MainActivity.offlinePages() {
    val body=scroll()
    heading(body,b("Offline pages","Офлайн-страницы"))
    
    val rows=line(true)
    var items=emptyList<Entry>()
    fun removePages(ids: Set<String>) {
        confirm(b("Delete offline pages?","Удалить офлайн-страницы?"),b("Selected: ","Выбрано: ")+ids.size) {
            db({
                ids.count { id ->
                    val file=archive(id)
                    if (!file.exists() || file.delete()) { store.remove(id); true } else false
                }
            }) { removed ->
                if(screen==ARCHIVE) { selected.clear(); selecting=false; render() }
                if (removed!=ids.size) notice(b("Some files could not be removed","Не все файлы удалены"))
            }
        }
    }
    fun matches() = items.filter { it.title.contains(searchText,true)||it.url.contains(searchText,true) }
    val selection = SelectionBar(this,body,{matches().map { it.id }},::removePages)
    fun show() {
        selection.resetRows()
        rows.removeAllViews()
        val matches=matches()
        if(matches.isEmpty()) empty(rows,if(items.isEmpty()) b("No offline pages","Нет офлайн-страниц") else b("No results","Нет результатов"),
            if(items.isEmpty()) b("Use Save page offline in the page menu.","В меню сайта выберите «Сохранить страницу офлайн».") else "","archive")
        val format=DateFormat.getDateInstance(DateFormat.SHORT)
        for(item in matches) {
            val size=android.text.format.Formatter.formatShortFileSize(this,item.extra.toLongOrNull()?:0)
            fun toggle() = selection.toggle(item.id)
            val card=row(rows,item.title,displayAddress(item.url)+" · "+format.format(Date(item.order))+" · "+size,
                favicon=item.url,menu={
                    if(selecting) toggle()
                    else contextActions(item.title,listOf(
                        MenuAction(b("Open original","Открыть оригинал"),"site"){newTab(item.url,private=false)},
                        MenuAction(b("Select","Выбрать"),"check"){toggle()},
                        MenuAction(b("Delete","Удалить"),"trash",danger=true){removePages(setOf(item.id))}
                    ))
                }) {
                if(selecting) toggle() else { offlineItem=item; go("reader") }
            }
            card.setPadding(dp(10),dp(10),0,dp(10))
            card.setOnLongClickListener { toggle(); true }
            selection.bind(item,card)
        }
        selection.update()
    }
    filter(body,b("Search offline pages","Поиск по страницам")) { searchText=it; selected.clear(); show() }

    body.addView(rows)
    db({ archiveIndex() }) {
        if(rows.isAttachedToWindow) { items=it; show() }
    }
}

internal fun MainActivity.readOffline(item: Entry) {
    val box=line(true)
    pane.addView(box)
    val top=line()
    top.addView(icon("back",b("Back","Назад")){back()})
    top.addView(label(b("Offline","Офлайн")+" · "+displayAddress(item.url),14f,bold=true).apply {
        maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.END
    },android.widget.LinearLayout.LayoutParams(0,-2,1f))
    top.addView(icon("site",b("Open original","Открыть оригинал")){newTab(item.url,private=false)})
    box.addView(top)
    val source=Uri.parse("content://app.horizon.one.archives/"+item.id)
    val view=WebView(this)
    reader=view
    view.settings.apply {
        javaScriptEnabled=false
        allowFileAccess=false
        blockNetworkLoads=true
        domStorageEnabled=false
        cacheMode=WebSettings.LOAD_NO_CACHE
        builtInZoomControls=true
        displayZoomControls=false
        loadWithOverviewMode=true
        useWideViewPort=true
    }
    view.isSaveEnabled=false
    view.setDownloadListener { _,_,_,_,_ -> notice(b("Archive unavailable","Архив недоступен")) }
    view.webViewClient=object:WebViewClient(){
        override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest)=true
        override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest):WebResourceResponse? {
            if(r.isForMainFrame && r.url==source) return null
            return WebResourceResponse("text/plain","UTF-8",java.io.ByteArrayInputStream(byteArrayOf()))
        }
        override fun onReceivedError(v:WebView,r:WebResourceRequest,e:WebResourceError) {
            if(r.isForMainFrame) notice(b("Archive unavailable","Архив недоступен"))
        }
        override fun onRenderProcessGone(v:WebView,detail:RenderProcessGoneDetail):Boolean {
            if(reader===v) back()
            return true
        }
    }
    box.addView(view,android.widget.LinearLayout.LayoutParams(-1,0,1f))
    view.loadUrl(source.toString())
}

internal fun MainActivity.releaseReader() {
    reader?.let { (it.parent as? android.view.ViewGroup)?.removeView(it); it.destroy() }
    reader=null
}
