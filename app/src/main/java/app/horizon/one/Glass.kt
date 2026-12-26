package app.horizon.one

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import kotlin.math.ceil
import kotlin.math.min

internal class GlassBackdrop(
    context: Context,
    private val source: View?,
    private val palette: Palette,
    private val dark: Boolean,
    cornerDp: Int,
    private val frozen: Boolean = false,
    private val dock: Boolean = false,
    private val modern: Boolean = false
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
    private val scrollListener = ViewTreeObserver.OnScrollChangedListener { refresh() }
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
            sheen = if (modern && !dark) daylight(h.toFloat()) else LinearGradient(0f, 0f, w * .7f, h.toFloat(),
                if (modern && dark) 0x33ffffff else if (dark) 0x13ffffff else 0x43ffffff, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            edge = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(),
                if (modern && dark) intArrayOf(0x92ffffff.toInt(),0x11ffffff,0x56ffffff)
                else if (modern) intArrayOf(0x70ffffff,0x37576c88,0x49576c88)
                else if (dark) intArrayOf(0x42ffffff, 0x13ffffff, 0x28ffffff)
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
        val renderer = if (!frozen && canvas.isHardwareAccelerated) hardware.value else null
        if (dirty && (sample == null || !frozen && SystemClock.uptimeMillis() - lastFrame >= 80)) capture(renderer == null)
        canvas.save()
        canvas.clipPath(outline)
        if (frozen) canvas.drawColor(if (dark) palette.raised else palette.bg)
        val image = sample
        if (image != null) {
            if (Build.VERSION.SDK_INT >= 31 && renderer != null) {
                renderer.record(image, width, height, imagePaint, bounds, lastFrame)
                renderer.draw(canvas)
            } else canvas.drawBitmap(image, null, bounds, imagePaint)
        }
        paint.color = when {
            modern && !dark -> if (image == null || frozen) 0xf6edf3fc.toInt() else 0xcaf5f9ff.toInt()
            image == null && modern -> palette.surface
            image == null -> if (dark) palette.raised else palette.bg
            dark -> if (frozen) 0xf51b1c20.toInt() else 0xb81b1c20.toInt()
            else -> if (frozen) 0xf6ffffff.toInt() else 0xbcffffff.toInt()
        }
        canvas.drawRect(bounds, paint)
        paint.alpha = 255
        if (modern) paint.alpha = if (dark) 178 else 205
        paint.shader = sheen
        canvas.drawRect(bounds, paint)
        paint.shader = null
        canvas.restore()

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density * .85f
        paint.alpha = if (modern) 255 else if (dock) 140 else 255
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
            target.scale(w.toFloat() / width, h.toFloat() / height)
            target.translate((sourcePosition[0] - position[0]).toFloat(), (sourcePosition[1] - position[1]).toFloat())
            behind.draw(target)
        } catch (_: RuntimeException) {
            bitmap.eraseColor(palette.bg)
        } finally {
            target.restore()
        }
        if (software || frozen) blur(bitmap, w, h)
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

