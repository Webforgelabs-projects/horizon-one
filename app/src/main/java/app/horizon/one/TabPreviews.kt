package app.horizon.one

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import android.view.View

internal class TabPreviews {
    private val cache = LruCache<String, Bitmap>(12)

    fun capture(page: Page, viewport: View) {
        if (page.private || page.crashed || page.failure != 0) return
        if (!page.session.isAttachedToWindow || viewport.width < 1 || viewport.height < 1) return
        val scale = minOf(1f, 240f / viewport.width)
        val width = (viewport.width * scale).toInt().coerceAtLeast(1)
        val height = minOf((viewport.height * scale).toInt(), 160).coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        bitmap.eraseColor(android.graphics.Color.WHITE)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        val rendered = runCatching { viewport.draw(canvas) }.isSuccess
        val reference = bitmap.getPixel(0, 0)
        val hasDetail = rendered && (0 until 8).any { row ->
            (0 until 8).any { column ->
                bitmap.getPixel(column * (width - 1) / 7, row * (height - 1) / 7) != reference
            }
        }
        if (hasDetail) cache.put(page.id, bitmap) else bitmap.recycle()
    }

    operator fun get(id: String): Bitmap? = cache.get(id)

    fun remove(id: String) { cache.remove(id) }

    fun clear() = cache.evictAll()
}

internal fun MainActivity.tabCountLabel(count: Int): String {
    val form = when {
        count % 100 in 11..14 -> "вкладок"
        count % 10 == 1 -> "вкладка"
        count % 10 in 2..4 -> "вкладки"
        else -> "вкладок"
    }
    return b(if (count == 1) "1 tab" else "$count tabs", "$count $form")
}
