package app.horizon.one

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.webkit.URLUtil

internal class Downloads(private val host: MainActivity) {
    private val transfers get() = Transfers.active
    private var privateGeneration = 0
    private val temporary = mutableListOf<Entry>()
    private val session = mutableMapOf<String,Pair<String?,String?>>()
    private val updates = mutableMapOf<String,(Transfer)->Unit>()
    private val removing = mutableSetOf<String>()
    init { Transfers.listener=java.lang.ref.WeakReference(this) }
    fun available() = !host.isDestroyed
    fun busy() = transfers.isNotEmpty()
    fun progress(t:Transfer) {
        if(available() && host.screen=="downloads") updates[t.item.id]?.invoke(t)
    }
    fun finished(t:Transfer,result:Entry) {
        if(t.private && temporary.none { it.id==t.item.id }) return
        if(result.extra.startsWith("saved") || t.cancel || t.private) session.remove(t.item.id)
        save(result,t.private)
        refresh()
    }

    fun accept(address: String, agent: String?, disposition: String?, mimeType: String?, private: Boolean, video:Boolean=false, cookie: () -> String?) {
        val mime = mimeType?.substringBefore(';')?.trim()?.takeIf { it.matches(Regex("[a-zA-Z0-9.+_-]+/[a-zA-Z0-9.+_-]+")) }
            ?: "application/octet-stream"
        val guessed=safeName(URLUtil.guessFileName(address, disposition, mime))
        val ext=mime.substringAfter('/')
        val title=if(video && !guessed.endsWith(".$ext",true)) guessed.take(140)+".$ext" else guessed
        val generation = privateGeneration
        host.confirm(host.b("Download file?", "Скачать файл?"), if (private)
            host.b("$title\nThe saved file will remain on this device after the private session ends.",
                "$title\nСохранённый файл останется на устройстве после завершения приватного сеанса.") else title, danger = false) {
            if (private && generation != privateGeneration) return@confirm
            val item = Entry(DOWNLOAD, title=title, url=if(private) "" else address)
            start(item,private,address,mime,agent,cookie(),video,false)
        }
    }

    private fun start(item:Entry,private:Boolean,address:String,mime:String,agent:String?,credentials:String?,video:Boolean,resume:Boolean) {
        val record=item.copy(extra="running\n$mime\n\n0\n$video")
        val task=Transfer(record,private,address,mime,agent,credentials,video,resume)
        if(Transfers.enqueue(host,task)){
            if(!private) session[item.id]=agent to if(credentials!=null) origin(address) else null
            save(record,private)
            refresh()
            host.notice(host.b("Download started","Загрузка началась"))
        } else host.notice(host.b("Cannot start download","Не удалось начать загрузку"))
    }

    private fun status(t:Transfer):String {
        fun size(n:Long)=Formatter.formatShortFileSize(host,n)
        if(t.publishing) return host.b("Saving file","Сохранение файла")
        val amount=if(t.total>0) size(t.bytes)+" / "+size(t.total) else size(t.bytes)
        if(t.speed<=0) return amount
        val eta=if(t.total>t.bytes) " · ~"+android.text.format.DateUtils.formatElapsedTime((t.total-t.bytes)/t.speed) else ""
        return amount+" · "+size(t.speed)+host.b("/s","/с")+eta
    }

    private fun save(item: Entry, private: Boolean) {
        if (private) {
            temporary.removeAll { it.id == item.id }
            temporary.add(item)
        } else host.put(item)
    }

    private fun refresh() {
        if (host.screen == "downloads" && !host.isDestroyed) host.render()
    }

    fun removeInterrupted() {
        host.db({
            storeInterrupted()
        }) { interrupted ->
            interrupted.forEach {
                val list = host.list(DOWNLOAD)
                val index = list.indexOfFirst { old -> old.id == it.id && old.extra.startsWith("running") }
                if (index >= 0 && !transfers.containsKey(it.id)) list[index] = it
            }
        }
    }

    private fun storeInterrupted(): List<Entry> {
        val interrupted = host.store.entries(DOWNLOAD).filter { it.extra.startsWith("running") && it.id !in transfers.keys }
            .map { entry ->
                val details=entry.extra.split('\n')
                val bytes=host.part(entry.id).length()
                entry.copy(extra=listOf(if(bytes>0) "paused" else "failed",details.getOrNull(1).orEmpty(),"",bytes,details.getOrNull(4)).joinToString("\n"))
            }
        host.store.putAll(interrupted)
        val retained=host.store.entries(DOWNLOAD).mapTo(hashSetOf()){it.id}
        host.noBackupFilesDir.resolve("transfers").listFiles()?.forEach {
            val id=it.name.substringBefore('.')
            if(id !in retained && !transfers.containsKey(id)) it.delete()
        }
        return interrupted
    }

    fun clearRows() = updates.clear()

    fun render() {
        clearRows()
        val parent = host.scroll()
        host.heading(parent, host.b("Downloads", "Загрузки"))
        val entries = (host.list(DOWNLOAD) + if (host.privateMode) temporary else emptyList()).sortedByDescending(Entry::order)
        if (entries.isEmpty()) host.empty(parent, host.b("No downloads", "Загрузок пока нет"),
            host.b("Files you save from websites appear here.", "Здесь появятся файлы, скачанные с сайтов."), "download")
        val selection=SelectionBar(host,parent,{ entries.map { it.id } },{ ids ->
            deletionMenu(entries.filter { it.id in ids })
        })
        selection.update()
        entries.forEach { item ->
            val details = item.extra.split('\n')
            val transfer = transfers[item.id]
            val status = if (transfer != null) status(transfer) else when (details.firstOrNull()) {
                "paused" -> host.b("Paused","Приостановлено")+" · "+Formatter.formatShortFileSize(host,details.getOrNull(3)?.toLongOrNull()?:0)
                "restart" -> host.b("Cannot resume · restart required","Продолжение недоступно · начните заново")
                "denied" -> host.b("Check access or renew link","Проверьте доступ или обновите ссылку")
                "space" -> host.b("Not enough space","Недостаточно места")
                "saved" -> Formatter.formatShortFileSize(host, details.getOrNull(3)?.toLongOrNull() ?: 0)
                "cancelled" -> host.b("Cancelled", "Отменено")
                "running" -> host.b("Finishing", "Завершение")
                else -> host.b("Failed", "Ошибка")
            }
            val type = details.getOrNull(1).orEmpty()
            val glyph = when {
                type.startsWith("image/") -> "image"
                type.startsWith("audio/") || type.startsWith("video/") -> "media"
                type.contains("zip") || type.contains("archive") -> "archive"
                else -> "document"
            }
            val card=host.row(parent, item.title, status, glyph, menu = { options(item) }) {
                if(host.selecting) selection.toggle(item.id) else options(item)
            }
            selection.bind(item,card)
            card.setPadding(host.dp(10),host.dp(8),0,host.dp(8))
            if (transfer != null) {
                val indicator = android.widget.ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal).apply {
                    isIndeterminate = transfer.total <= 0L
                    max = 1000
                    if (!isIndeterminate) progress = (1000.0 * transfer.bytes / transfer.total).toInt().coerceIn(0, max)
                    progressTintList = android.content.res.ColorStateList.valueOf(host.colors.accent)
                }
                val detail=(card.getChildAt(1) as android.widget.LinearLayout).getChildAt(2) as android.widget.TextView
                updates[item.id]={ task ->
                    detail.text=status(task)
                    indicator.isIndeterminate=task.total<=0
                    if(task.total>0) indicator.setProgress((1000.0*task.bytes/task.total).toInt().coerceIn(0,1000),host.animate())
                }
                parent.addView(indicator, android.widget.LinearLayout.LayoutParams(-1, host.dp(3)).apply {
                    marginStart = host.dp(12); marginEnd = host.dp(12)
                })
            }
        }
    }

    private fun options(item: Entry) {
        val details = item.extra.split('\n')
        val mime = details.getOrNull(1) ?: "application/octet-stream"
        val uri = details.getOrNull(2)?.takeIf { details.first()=="saved" && it.startsWith("content://media/") }?.let(Uri::parse)
        val transfer = transfers[item.id]
        val private = temporary.any { it.id == item.id }
        if(item.id in removing) return
        val actions = mutableListOf<MenuAction>()
        if (transfer != null) {
            if(!private && !transfer.publishing) actions += MenuAction(host.b("Pause","Приостановить"),"pause") {
                transfer.pause=true
            }
            actions += MenuAction(host.b("Cancel download","Отменить загрузку"),"close") { transfer.cancel=true }
        } else {
            if(!private && uri==null && item.url.startsWith("https://")){
                val video=details.getOrNull(4)=="true"
                fun retry(resume:Boolean) {
                    val prior=session[item.id]
                    val cookies=if(prior?.second!=null && prior.second==origin(item.url) && host.setting("cookies","firstParty")!="block")
                        android.webkit.CookieManager.getInstance().getCookie(item.url) else null
                    start(item,false,item.url,mime,prior?.first,cookies,video,resume)
                }
                if(details.first() in listOf("paused","failed","space") && (details.getOrNull(3)?.toLongOrNull()?:0)>0)
                    actions+=MenuAction(host.b("Resume","Продолжить"),"resume"){retry(true)}
                actions+=MenuAction(host.b("Restart download","Начать заново"),"refresh"){
                    host.confirm(host.b("Restart download?","Начать заново?"),item.title,danger=false){retry(false)}
                }
            }
            if (uri != null) {
                if (!mime.equals("application/vnd.android.package-archive", true) && !item.title.endsWith(".apk", true)) {
                    actions += MenuAction(host.b("Open file", "Открыть файл"), "document") {
                        host.launch(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }
                }
                actions += MenuAction(host.b("Share file", "Поделиться файлом"), "share") {
                    val share = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(item.title, uri) }
                    host.launch(Intent.createChooser(share, null))
                }
            } else if (item.url.isNotEmpty()) actions += MenuAction(host.b("Retry from website", "Повторить с сайта"), "refresh") { host.newTab(item.url) }
        }
        actions += deleteActions(listOf(item))
        host.contextActions(item.title, actions)
    }

    private fun deletionMenu(items:List<Entry>) {
        if(items.isNotEmpty()) host.contextActions(host.b("Remove downloads","Удалить загрузки"),deleteActions(items))
    }

    private fun deleteActions(items:List<Entry>):List<MenuAction> {
        val actions=mutableListOf<MenuAction>()
        fun offer(files:Boolean,title:String,detail:String) {
            actions += MenuAction(title,if(files) "trash" else "close",danger=true) {
                host.confirm(title+"?",detail) { delete(items,files) }
            }
        }
        offer(false,host.b("Remove from downloads","Убрать из истории загрузок"),
            host.b("Saved files will remain. Unfinished transfers will be cancelled.",
                "Сохранённые файлы останутся. Незавершённые загрузки будут отменены."))
        if(items.any { it.extra.startsWith("saved\n") || transfers.containsKey(it.id) })
            offer(true,host.b("Delete completely","Удалить полностью"),
                host.b("Remove records and delete accessible files. Unfinished transfers will be cancelled.",
                    "Записи и доступные файлы будут удалены. Незавершённые загрузки будут отменены."))
        return actions
    }

    private enum class Result { RECORD, DELETED, MISSING, FAILED }

    private fun deleteFile(item:Entry):Result {
        val details=item.extra.split('\n')
        if(details.first()!="saved") return Result.RECORD
        val uri=details.getOrNull(2)?.let(Uri::parse) ?: return Result.FAILED
        if(uri.scheme!="content" || uri.authority!="media" || uri.lastPathSegment?.toLongOrNull()==null)
            return Result.FAILED
        return try {
            if(host.contentResolver.delete(uri,null,null)>0) Result.DELETED
            else host.contentResolver.query(uri,arrayOf("_id"),null,null,null)?.use {
                if(it.moveToFirst()) Result.FAILED else Result.MISSING
            } ?: Result.FAILED
        } catch (_:java.io.FileNotFoundException) { Result.MISSING }
        catch (_:Exception) { Result.FAILED }
    }

    private fun delete(items:List<Entry>,files:Boolean) {
        val ids=items.mapTo(mutableSetOf()){it.id}
        if(ids.any { it in removing }) return
        removing.addAll(ids)
        val ready=mutableListOf<Entry>()
        fun collect(entry:Entry) {
            ready.add(entry)
            if(ready.size!=ids.size) return
            val records=ready.toList()
            host.db({
                runCatching {
                    val outcomes=records.map { item ->
                        host.discardPart(item.id)
                        if(files) deleteFile(item) else Result.RECORD
                    }
                    host.store.replaceEntries(ids)
                    outcomes
                }.getOrNull()
            }) { results ->
                removing.removeAll(ids)
                if(results==null) {
                    host.notice(host.b("Could not finish removal","Не удалось завершить удаление"))
                    return@db
                }
                ids.forEach(session::remove)
                temporary.removeAll { it.id in ids }
                host.list(DOWNLOAD).removeAll { it.id in ids }
                if(host.screen=="downloads") {
                    host.selected.removeAll(ids)
                    host.selecting=host.selected.isNotEmpty()
                    refresh()
                }
                val deleted=results.count { it==Result.DELETED }
                val failed=results.count { it==Result.FAILED || it==Result.MISSING }
                val n=results.size
                host.notice(if(n>1 && !files) host.b("Records removed: $n","Записей удалено: $n")
                else if(n>1) host.b("Records removed: $n · Files deleted: $deleted · Unavailable: $failed",
                    "Записей удалено: $n · Файлов: $deleted · Недоступно: $failed")
                else when(results.single()) {
                    Result.RECORD -> host.b("Removed from downloads","Удалено из истории загрузок")
                    Result.DELETED -> host.b("File deleted","Файл удалён")
                    Result.MISSING -> host.b("Record removed. File not found.","Запись удалена. Файл не найден.")
                    Result.FAILED -> host.b("Record removed. Could not delete file.","Запись удалена. Не удалось удалить файл.")
                })
            }
        }
        val latest=(temporary+host.list(DOWNLOAD)).associateBy { it.id }
        for(item in items) {
            val task=transfers[item.id]
            if(task==null) collect(latest[item.id] ?: item)
            else {
                task.afterCancel=::collect
                task.cancel=true
            }
        }
    }

    fun endPrivate() {
        privateGeneration++
        transfers.values.filter(Transfer::private).forEach { it.cancel=true }
        temporary.clear()
    }
}

private fun safeName(raw: String): String =
    raw.take(240).map { if (it.isISOControl() || it in "/\\:*?\"<>|" || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069') '_' else it }
        .joinToString("").trim(' ', '.').take(150).ifEmpty { "download" }

internal fun MainActivity.clearPrivateUploads() = downloads.endPrivate()
