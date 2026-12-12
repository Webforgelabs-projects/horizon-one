package app.horizon.one

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.os.Trace
import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import kotlin.math.ceil
import kotlin.math.min

/** One low-resolution capture for the adjacent browser controls in a draw traversal. */
internal class BrowserBackdrop(private val source: View, private val strip: View, private val background: Int) {
    private var lastSoftwareDraw = -150L
    private val stripPosition = IntArray(2)
    private val sourcePosition = IntArray(2)
    private val crop = Rect()
    private val destination = Rect()
    private val filter = Paint(Paint.FILTER_BITMAP_FLAG)
    private var sample: Bitmap? = null
    private var captureCanvas: Canvas? = null
    private var frame = Long.MIN_VALUE
    private var capturedX = 0
    private var capturedY = 0

    fun copyTo(target: Canvas, position: IntArray, width: Int, height: Int, w: Int, h: Int): Boolean {
        if (strip.width <= 0 || strip.height <= 0 || !strip.isShown) return false
        strip.getLocationOnScreen(stripPosition)
        val left = position[0] - stripPosition[0]
        val top = position[1] - stripPosition[1]
        // Panels translate over a fixed viewport. Sample the resting position while they move.
        stripPosition[1] -= kotlin.math.round(strip.translationY).toInt()
        if (left < 0 || top < 0 || left + width > strip.width || top + height > strip.height) return false
        val now = SystemClock.uptimeMillis()
        val scale = min(.25f / strip.resources.displayMetrics.density, 160f / strip.width)
        val sw = ceil(strip.width * scale).toInt().coerceAtLeast(1)
        val sh = ceil(strip.height * scale).toInt().coerceAtLeast(1)
        if (sample?.width != sw || sample?.height != sh) {
            sample = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
            captureCanvas = Canvas(requireNotNull(sample))
            frame = Long.MIN_VALUE
        }
        val bitmap = requireNotNull(sample)
        if (frame == Long.MIN_VALUE || capturedX != stripPosition[0] || capturedY != stripPosition[1] ||
            (frame != strip.drawingTime && now - lastSoftwareDraw >= 92)) {
            val canvas = requireNotNull(captureCanvas)
            bitmap.eraseColor(background)
            source.getLocationOnScreen(sourcePosition)
            canvas.save()
            Trace.beginSection("Horizon WebView backdrop")
            try {
                canvas.scale(sw.toFloat() / strip.width, sh.toFloat() / strip.height)
                canvas.translate((sourcePosition[0] - stripPosition[0]).toFloat(), (sourcePosition[1] - stripPosition[1]).toFloat())
                source.draw(canvas)
                frame = strip.drawingTime
                lastSoftwareDraw = SystemClock.uptimeMillis()
                capturedX = stripPosition[0]
                capturedY = stripPosition[1]
            } finally {
                Trace.endSection()
                canvas.restore()
            }
        }
        copyRegion(bitmap, target, left, top, width, height, w, h)
        return true
    }

    private fun copyRegion(bitmap: Bitmap, target: Canvas, left: Int, top: Int, width: Int, height: Int, w: Int, h: Int) {
        crop.set(left * bitmap.width / strip.width, top * bitmap.height / strip.height,
            ceil((left + width).toFloat() * bitmap.width / strip.width).toInt(),
            ceil((top + height).toFloat() * bitmap.height / strip.height).toInt())
        destination.set(0, 0, w, h)
        target.drawBitmap(bitmap, crop, destination, filter)
    }
}

internal class GlassBackdrop(
    context: Context,
    private val source: View?,
    private val palette: Palette,
    private val dark: Boolean,
    cornerDp: Int,
    private val frozen: Boolean = false,
    private val shared: BrowserBackdrop? = null,
    private val dock: Boolean = false
) : View(context) {
    private val density = resources.displayMetrics.density
    private val radius = cornerDp * density
    private val bounds = RectF()
    private val outline = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val position = IntArray(2)
    private val sourcePosition = IntArray(2)
    private var sheen: LinearGradient? = null
    private var edge: LinearGradient? = null
    private var sample: Bitmap? = null
    private var sampleCanvas: Canvas? = null
    private var pixels = IntArray(0)
    private var work = IntArray(0)
    private var lastFrame = -100L
    private var observer: ViewTreeObserver? = null
    private var refreshQueued = false
    private val invalidateSample = Runnable {
        refreshQueued = false
        if (isShown && dirty) invalidate()
    }
    private val scrollListener = ViewTreeObserver.OnScrollChangedListener { if (shared == null) refresh() }
    private val hardware = lazy { if (Build.VERSION.SDK_INT >= 31) HardwareBlur(11f * density) else null }
    private var dirty = true
    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun refresh() {
        if (source == null || frozen || !isShown) return
        dirty = true
        val remaining = 80 - (SystemClock.uptimeMillis() - lastFrame)
        if (refreshQueued) return
        refreshQueued = true
        postDelayed(invalidateSample, remaining.coerceAtLeast(0))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!frozen) observer = source?.viewTreeObserver?.also { it.addOnScrollChangedListener(scrollListener) }
        dirty = true
    }

    override fun onDetachedFromWindow() {
        observer?.takeIf { it.isAlive }?.removeOnScrollChangedListener(scrollListener)
        observer = null
        removeCallbacks(invalidateSample)
        refreshQueued = false
        sample = null
        sampleCanvas = null
        if (Build.VERSION.SDK_INT >= 31 && hardware.isInitialized()) hardware.value?.discard()
        pixels = IntArray(0)
        work = IntArray(0)
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(0, widthMeasureSpec), resolveSize(0, heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        bounds.set(.5f, .5f, w - .5f, h - .5f)
        outline.rewind()
        outline.addRoundRect(bounds, radius, radius, Path.Direction.CW)
        if (w > 0 && h > 0) {
            sheen = LinearGradient(0f, 0f, w * .7f, h.toFloat(),
                if (dark) 0x13ffffff else 0x43ffffff, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            edge = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(),
                if (dark) intArrayOf(0x42ffffff, 0x13ffffff, 0x28ffffff)
                else intArrayOf(0xbaffffff.toInt(), 0x16485165, 0x43485165),
                floatArrayOf(0f, .46f, 1f), Shader.TileMode.CLAMP)
        }
        dirty = true
    }

    fun prepare(force: Boolean = false) {
        if (width > 1 && height > 1 && (dirty || force)) {
            capture(Build.VERSION.SDK_INT < 31 || !isHardwareAccelerated)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 1 || height <= 1) return
        val renderer = if (canvas.isHardwareAccelerated) hardware.value else null
        if (dirty && (sample == null || !frozen && SystemClock.uptimeMillis() - lastFrame >= 80)) capture(renderer == null)
        canvas.save()
        canvas.clipPath(outline)
        val image = sample
        if (image != null) {
            if (Build.VERSION.SDK_INT >= 31 && renderer != null) {
                renderer.record(image, width, height, imagePaint, bounds, lastFrame)
                renderer.draw(canvas)
            } else canvas.drawBitmap(image, null, bounds, imagePaint)
        }
        paint.color = when {
            image == null -> if (dark) palette.raised else palette.bg
            dark -> if (frozen) 0xe21b1c20.toInt() else 0xb81b1c20.toInt()
            else -> if (frozen) 0xe9ffffff.toInt() else 0xbcffffff.toInt()
        }
        canvas.drawRect(bounds, paint)
        paint.alpha = 255
        paint.shader = sheen
        canvas.drawRect(bounds, paint)
        paint.shader = null
        canvas.restore()

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density * .85f
        paint.alpha = if (dock) 140 else 255
        paint.shader = edge
        canvas.drawPath(outline, paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
    }

    private fun capture(software: Boolean) {
        val behind = source ?: return
        if (!behind.isLaidOut || !behind.isAttachedToWindow) return
        dirty = false
        lastFrame = SystemClock.uptimeMillis()
        val scale = min(.25f / density, min(160f / width, 190f / height))
        val w = ceil(width * scale).toInt().coerceAtLeast(1)
        val h = ceil(height * scale).toInt().coerceAtLeast(1)
        if (sample?.width != w || sample?.height != h) {
            sample = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            sampleCanvas = Canvas(requireNotNull(sample))
        }
        val bitmap = requireNotNull(sample)
        val target = requireNotNull(sampleCanvas)
        getLocationOnScreen(position)
        behind.getLocationOnScreen(sourcePosition)
        bitmap.eraseColor(palette.bg)
        target.save()
        try {
            if (shared?.copyTo(target, position, width, height, w, h) != true) {
                target.scale(w.toFloat() / width, h.toFloat() / height)
                target.translate((sourcePosition[0] - position[0]).toFloat(), (sourcePosition[1] - position[1]).toFloat())
                behind.draw(target)
            }
        } catch (_: RuntimeException) {
            bitmap.eraseColor(palette.bg)
        } finally {
            target.restore()
        }
        if (software) blur(bitmap, w, h)
    }

    private fun blur(bitmap: Bitmap, w: Int, h: Int) {
            if (pixels.size < w * h) {
                pixels = IntArray(w * h)
                work = IntArray(w * h)
            }
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            repeat(2) {
                boxBlur(pixels, work, w, h, 1, w, 2)
                boxBlur(work, pixels, h, w, w, 1, 2)
            }
            bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun boxBlur(input: IntArray, output: IntArray, length: Int, lines: Int, step: Int, stride: Int, blur: Int) {
        val divisor = blur * 2 + 1
        repeat(lines) { line ->
            val offset = line * stride
            var red = 0
            var green = 0
            var blue = 0
            for (index in -blur..blur) {
                val pixel = input[offset + index.coerceIn(0, length - 1) * step]
                red += pixel shr 16 and 255
                green += pixel shr 8 and 255
                blue += pixel and 255
            }
            repeat(length) { index ->
                output[offset + index * step] = Color.rgb(red / divisor, green / divisor, blue / divisor)
                val removed = input[offset + (index - blur).coerceAtLeast(0) * step]
                val added = input[offset + (index + blur + 1).coerceAtMost(length - 1) * step]
                red += (added shr 16 and 255) - (removed shr 16 and 255)
                green += (added shr 8 and 255) - (removed shr 8 and 255)
                blue += (added and 255) - (removed and 255)
            }
        }
    }

    @RequiresApi(31)
    private class HardwareBlur(radius: Float) {
        private val node = RenderNode("Horizon backdrop").apply {
            setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
        }

        private var frame = Long.MIN_VALUE

        fun record(bitmap: Bitmap, width: Int, height: Int, paint: Paint, bounds: RectF, sampleFrame: Long) {
            if (frame == sampleFrame && node.hasDisplayList()) return
            frame = sampleFrame
            node.setPosition(0, 0, width, height)
            val recording = node.beginRecording()
            try {
                recording.drawBitmap(bitmap, null, bounds, paint)
            } finally {
                node.endRecording()
            }
        }

        fun draw(canvas: Canvas) = canvas.drawRenderNode(node)

        fun discard() = node.discardDisplayList()
    }
}

