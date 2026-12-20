package app.horizon.one

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.net.URI
import java.security.MessageDigest

internal class Favicons(private val host: MainActivity) {
    private val bitmaps = LruCache<String, Bitmap>(40)
    private val cache by lazy { host.cacheDir.resolve("site-icons-v2") }

    private fun origin(url: String): String? {
        val web = Address.web(url) ?: return null
        val uri = URI(web)
        if (uri.scheme != "https") return null
        return "${uri.scheme}://${uri.rawAuthority}"
    }

    private val keys = LruCache<String, String>(64)
    private fun key(origin: String): String {
        keys.get(origin)?.let { return it }
        val digits = "0123456789abcdef"
        val hash = MessageDigest.getInstance("SHA-256").digest(origin.encodeToByteArray())
        return buildString(64) {
            for (byte in hash) {
                val value = byte.toInt() and 255
                append(digits[value ushr 4])
                append(digits[value and 15])
            }
        }.also { keys.put(origin, it) }
    }

    fun remember(url: String, bitmap: Bitmap) {
        val origin = origin(url) ?: return
        val key = key(origin)
        if (bitmap.width !in 1..512 || bitmap.height !in 1..512) return
        val factor = minOf(1f, 48f / maxOf(bitmap.width, bitmap.height))
        val scaled = Bitmap.createScaledBitmap(bitmap, (bitmap.width * factor).toInt().coerceAtLeast(1),
            (bitmap.height * factor).toInt().coerceAtLeast(1), true)
        if (bitmaps.get(key)?.sameAs(scaled) == true) return
        bitmaps.put(key, scaled)
        host.disk { synchronized(this) {
            if (bitmaps.get(key) === scaled) runCatching { persist(cache.resolve("$key.png"), scaled) }
        } }
    }

    fun removeUnused(store:Store) {
        val candidates = cache.listFiles()?.mapTo(hashSetOf()) { it.nameWithoutExtension } ?: return
        candidates.addAll(bitmaps.snapshot().keys)
        if(candidates.isEmpty()) return
        val sql="SELECT url FROM entries WHERE url != '' UNION ALL SELECT url FROM history"
        store.readableDatabase.rawQuery(sql,null).use { cursor ->
            while(candidates.isNotEmpty() && cursor.moveToNext()) {
                val url=cursor.getString(0)
                if(!url.startsWith("https://")) continue
                val authority=url.substringBefore('?').substringBefore('#').indexOf('/',8)
                val site=if(authority>=0) url.substring(0,authority) else url.substringBefore('?').substringBefore('#')
                candidates.remove(key(site))
            }
        }
        synchronized(this) {
            for(id in candidates) {
                bitmaps.remove(id)
                android.util.AtomicFile(cache.resolve("$id.png")).delete()
            }
        }
    }

    private fun persist(diskFile: File, bitmap: Bitmap) {
        cache.mkdirs()
        val target = android.util.AtomicFile(diskFile)
        val output = target.startWrite()
        try {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            target.finishWrite(output)
        } catch (failure: Exception) {
            target.failWrite(output)
            throw failure
        }
        cache.listFiles()?.sortedByDescending(File::lastModified)?.drop(256)?.forEach(File::delete)
    }

    fun bind(view: ImageView, url: String, available: () -> Unit = {}) {
        val origin = origin(url) ?: return
        val key = key(origin)
        view.tag = key
        bitmaps.get(key)?.let { view.setImageBitmap(it); available(); return }
        host.disk {
            val bitmap = runCatching { BitmapFactory.decodeFile(cache.resolve("$key.png").path) }.getOrNull() ?: return@disk
            host.runOnUiThread {
                if (view.tag == key && !host.isDestroyed) {
                    val current = bitmaps.get(key) ?: bitmap.also { bitmaps.put(key, it) }
                    view.setImageBitmap(current)
                    available()
                }
            }
        }
    }
}
