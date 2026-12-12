package app.horizon.one

import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.text.format.Formatter
import android.webkit.URLUtil
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal class Downloads(private val host: MainActivity) {
    private class Transfer(val item: Entry, val private: Boolean, val generation: Int) {
        val cancelled = AtomicBoolean()
        @Volatile var bytes = 0L
        @Volatile var total = 0L
    }

    private val transfers = ConcurrentHashMap<String, Transfer>()
    private var privateGeneration = 0
    private val temporary = mutableListOf<Entry>()
    private val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    fun accept(address: String, agent: String?, disposition: String?, mimeType: String?, private: Boolean, cookie: () -> String?) {
        val mime = mimeType?.substringBefore(';')?.trim()?.takeIf { it.matches(Regex("[a-zA-Z0-9.+_-]+/[a-zA-Z0-9.+_-]+")) }
            ?: "application/octet-stream"
        val title = safeName(URLUtil.guessFileName(address, disposition, mime))
        val generation = privateGeneration
        host.confirm(host.b("Download file?", "Скачать файл?"), if (private)
            host.b("$title\nThe saved file will remain on this device after the private session ends.",
                "$title\nСохранённый файл останется на устройстве после завершения приватного сеанса.") else title, danger = false) {
            if (private && generation != privateGeneration) return@confirm
            val item = Entry(DOWNLOAD, title = title, url = if (private) "" else address, extra = "running\n$mime")
            val transfer = Transfer(item, private, generation)
            val credentials = cookie()
            transfers[item.id] = transfer
            save(item, private)
            host.disk { write(transfer, address, agent, credentials, mime) }
            host.notice(host.b("Download started", "Загрузка началась"))
        }
    }

    private fun write(transfer: Transfer, address: String, agent: String?, cookie: String?, mime: String) {
        val record = transfer.item
        var uri: Uri? = null
        val resolver = host.contentResolver
        val result = runCatching {
            check(!transfer.cancelled.get())
            val connection = URL(address).openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 15_000
                connection.readTimeout = 20_000
                connection.setRequestProperty("Accept-Encoding", "identity")
                agent?.takeUnless { it.any(Char::isISOControl) }?.let { connection.setRequestProperty("User-Agent", it) }
                cookie?.takeUnless { it.any(Char::isISOControl) }?.let { connection.setRequestProperty("Cookie", it) }
                check(connection.responseCode in 200..299 && connection.responseCode != 206)
                transfer.total = connection.contentLengthLong.coerceAtLeast(0)
                connection.inputStream.use { input ->
                    val destination = requireNotNull(resolver.insert(collection, ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, record.title)
                        put(MediaStore.MediaColumns.MIME_TYPE, mime)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Horizon One")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }))
                    uri = destination
                    requireNotNull(resolver.openOutputStream(destination, "w")).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var lastUpdate = 0L
                        while (!transfer.cancelled.get()) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            transfer.bytes += count
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now - lastUpdate >= 700) {
                                lastUpdate = now
                                host.runOnUiThread { refresh() }
                            }
                        }
                        check(!transfer.cancelled.get())
                        check(transfer.total <= 0 || transfer.total == transfer.bytes)
                    }
                    val name = resolver.query(destination, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: record.title
                    check(resolver.update(destination, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
                    record.copy(title = name, extra = "saved\n$mime\n$destination\n${transfer.bytes}")
                }
            } finally {
                connection.disconnect()
            }
        }.getOrElse {
            uri?.let { file -> runCatching { resolver.delete(file, null, null) } }
            record.copy(extra = if (transfer.cancelled.get()) "cancelled\n$mime" else "failed\n$mime")
        }
        transfers.remove(record.id)
        host.runOnUiThread {
            if (!transfer.private || transfer.generation == privateGeneration) {
                save(result, transfer.private)
                refresh()
            }
        }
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
        val interrupted = host.store.entries(DOWNLOAD).filter { it.extra.startsWith("running") }
            .map { it.copy(extra = it.extra.replaceFirst("running", "failed")) }
        host.store.putAll(interrupted)
        return interrupted
    }

    fun render() {
        val parent = host.scroll()
        host.heading(parent, host.b("Downloads", "Загрузки"))
        val entries = (host.list(DOWNLOAD) + if (host.privateMode) temporary else emptyList()).sortedByDescending(Entry::order)
        if (entries.isEmpty()) host.empty(parent, host.b("No downloads", "Загрузок пока нет"),
            host.b("Files you save from websites appear here.", "Здесь появятся файлы, скачанные с сайтов."), "download")
        entries.forEach { item ->
            val details = item.extra.split('\n')
            val transfer = transfers[item.id]
            val status = if (transfer != null) {
                val size = Formatter.formatShortFileSize(host, transfer.bytes)
                if (transfer.total > 0L) "$size / ${Formatter.formatShortFileSize(host, transfer.total)}" else size
            } else when (details.firstOrNull()) {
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
            host.row(parent, item.title, status, glyph, menu = { options(item) }) { options(item) }
            if (transfer != null) {
                val indicator = android.widget.ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal).apply {
                    isIndeterminate = transfer.total <= 0L
                    max = 1000
                    if (!isIndeterminate) progress = (1000.0 * transfer.bytes / transfer.total).toInt().coerceIn(0, max)
                    progressTintList = android.content.res.ColorStateList.valueOf(host.colors.accent)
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
        val uri = details.getOrNull(2)?.let(Uri::parse)
        val transfer = transfers[item.id]
        val private = temporary.any { it.id == item.id }
        fun removeRecord() {
            if (private) temporary.removeAll { it.id == item.id } else host.remove(item)
            refresh()
        }
        val actions = mutableListOf<MenuAction>()
        if (transfer != null) actions += MenuAction(host.b("Cancel download", "Отменить загрузку"), "stop") {
            transfer.cancelled.set(true)
        } else {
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
                actions += MenuAction(host.b("Delete file", "Удалить файл"), "trash", danger = true) {
                    host.confirm(host.b("Delete downloaded file?", "Удалить скачанный файл?"), item.title) {
                        host.disk {
                            val ok = runCatching { host.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)
                            host.runOnUiThread {
                                if (ok) removeRecord() else host.notice(host.b("Could not delete file", "Не удалось удалить файл"))
                            }
                        }
                    }
                }
            } else if (item.url.isNotEmpty()) actions += MenuAction(host.b("Retry from website", "Повторить с сайта"), "refresh") { host.newTab(item.url, private = false) }
            actions += MenuAction(host.b("Remove from list", "Убрать из списка"), "trash", danger = true, run = ::removeRecord)
        }
        host.contextActions(item.title, actions)
    }

    fun endPrivate() {
        privateGeneration++
        transfers.values.filter(Transfer::private).forEach { it.cancelled.set(true) }
        temporary.clear()
    }
}

private fun safeName(raw: String): String =
    raw.take(240).map { if (it.isISOControl() || it in "/\\:*?\"<>|" || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069') '_' else it }
        .joinToString("").trim(' ', '.').take(150).ifEmpty { "download" }

internal fun MainActivity.clearPrivateUploads() = downloads.endPrivate()
