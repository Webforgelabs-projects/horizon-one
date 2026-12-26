package app.horizon.one

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import android.view.View

internal class TabPreviews {
    private val cache = object : LruCache<String, Bitmap>(3 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    private var transient: Pair<String, Bitmap>? = null

    fun takeTransient(id: String?): Bitmap? {
        val frame = transient
        transient = null
        return frame?.takeIf { it.first == id }?.second
    }

    fun capture(page: Page, viewport: View) {
        if (page.crashed || page.failure != 0) return
        if (!page.session.isAttachedToWindow || viewport.width < 1 || viewport.height < 1) return
        val scale = minOf(1f, 240f / viewport.width, 432f / viewport.height)
        val width = (viewport.width * scale).toInt().coerceAtLeast(1)
        val height = (viewport.height * scale).toInt().coerceAtLeast(1)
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
        when {
            !hasDetail -> bitmap.recycle()
            page.private -> transient = page.id to bitmap
            else -> cache.put(page.id, bitmap)
        }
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

internal fun View.findPreview(id: String): View? {
    if (visibility != View.VISIBLE) return null
    if (transitionName == "preview-$id") return this
    if (this is android.view.ViewGroup) {
        for (index in 0 until childCount) getChildAt(index).findPreview(id)?.let { return it }
    }
    return null
}

internal fun MainActivity.boundsOf(view: View): android.graphics.Rect {
    val bounds = android.graphics.Rect(0, 0, view.width, view.height)
    root.offsetDescendantRectToMyCoords(view, bounds)
    return bounds
}

internal class PageMotion {
    private var motion: android.animation.ValueAnimator? = null
    fun cancel() { motion?.cancel() }

    fun expand(view: View, from: android.graphics.Rect, to: android.graphics.Rect) {
        if (from.isEmpty || to.isEmpty || !from.intersects(to.left, to.top, to.right, to.bottom)) return
        cancel()
        val scale = maxOf(from.width().toFloat() / to.width(), from.height().toFloat() / to.height())
        val dx = from.exactCenterX() - to.exactCenterX()
        val dy = from.exactCenterY() - to.exactCenterY()
        val clip = android.graphics.Rect()
        fun place(t: Float) {
            val value = 1f + (scale - 1f) * t
            view.scaleX = value
            view.scaleY = value
            view.translationX = dx * t
            view.translationY = dy * t
            val x = ((to.width() - from.width() / scale) * t / 2).toInt()
            val y = ((to.height() - from.height() / scale) * t / 2).toInt()
            clip.set(x, y, to.width() - x, to.height() - y)
            view.clipBounds = clip
        }
        place(1f)
        motion = android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
            duration = UI.screen
            interpolator = UI.ease
            addUpdateListener { place(1f - it.animatedFraction) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    place(0f)
                    view.clipBounds = null
                    motion = null
                }
            })
        }
        motion?.start()
    }

    fun shrink(host: MainActivity, image: Bitmap, from: android.graphics.Rect, to: android.graphics.Rect) {
        if (from.isEmpty || to.isEmpty) return
        cancel()
        val parent = host.root
        val rect = android.graphics.RectF()
        val crop = android.graphics.RectF()
        val path = android.graphics.Path()
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG)
        val radius = host.dp(if (host.modern) 14 else 10).toFloat()
        val layer = object : View(host) {
            var fraction = 0f
            override fun onDraw(canvas: Canvas) {
                fun mix(a: Int, b: Int) = a + (b - a) * fraction
                rect.set(mix(from.left, to.left), mix(from.top, to.top), mix(from.right, to.right), mix(from.bottom, to.bottom))
                val scale = maxOf(rect.width() / image.width, rect.height() / image.height)
                val w = image.width * scale
                val h = image.height * scale
                val x = rect.centerX() - w / 2
                val y = rect.centerY() - h / 2
                crop.set(x, y, x + w, y + h)
                val r = radius * fraction
                path.rewind()
                path.addRoundRect(rect, r, r, android.graphics.Path.Direction.CW)
                val state = canvas.save()
                canvas.clipPath(path)
                canvas.drawBitmap(image, null, crop, paint)
                canvas.restoreToCount(state)
            }
        }
        layer.layout(0, 0, parent.width, parent.height)
        parent.overlay.add(layer)
        motion = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = UI.screen
            interpolator = UI.ease
            addUpdateListener { layer.fraction = it.animatedFraction; layer.invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    parent.overlay.remove(layer)
                    motion = null
                }
            })
        }
        motion?.start()
    }
}
