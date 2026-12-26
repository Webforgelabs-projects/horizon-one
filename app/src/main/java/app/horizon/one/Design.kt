package app.horizon.one

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import androidx.core.graphics.ColorUtils
import android.view.View

internal data class Palette(val bg: Int, val surface: Int, val raised: Int, val ink: Int, val muted: Int, val line: Int, val accent: Int, val onAccent: Int, val selected: Int, val privateTint: Int) {
    companion object {
        fun forTheme(dark: Boolean): Palette {
            val colors = if (dark) listOf("#111214", "#1D1F23", "#25272C", "#F4F5F7", "#A1A4AD", "#2E3035", "#C2C7D5", "#17191D", "#303239", "#C9C1D5")
            else listOf("#FFFFFF", "#F4F5F7", "#FFFFFF", "#17191D", "#686D76", "#E5E7EB", "#4B546D", "#FFFFFF", "#E9EBF0", "#654C7C")
            val c = colors.map(Color::parseColor)
            return Palette(c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7], c[8], c[9])
        }
    }
}

internal fun shape(color: Int, radius: Float, stroke: Int = Color.TRANSPARENT): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
        if (stroke != Color.TRANSPARENT) setStroke(1, stroke)
    }

internal fun focusSurface(color: Int, radius: Float, ink: Int, stroke: Int = Color.TRANSPARENT) =
    StateListDrawable().apply {
        val feedbackInk = if (color == ink) {
            if (ColorUtils.calculateLuminance(color) > .5) Color.BLACK else Color.WHITE
        } else ink
        addState(intArrayOf(android.R.attr.state_focused),
            shape(color, radius, ColorUtils.setAlphaComponent(feedbackInk, 105)))
        addState(intArrayOf(), shape(color, radius, stroke))
    }

internal data class MenuAction(val title: String, val glyph: String, val group: Int = 0, val danger: Boolean = false, val run: () -> Unit)

internal object UI {
    const val gutter = 18
    const val touch = 48
    const val card = 18
    const val floating = 26
    const val screen = 240L
    const val control = 180L
    const val indicator = 260L
    const val sheet = 280L
    const val navigation = 58
    const val search = 50
    val spring = android.animation.TimeInterpolator { t ->
        val decay = kotlin.math.exp(-7.0 * t)
        ((1 - (1 + 7 * t) * decay) / (1 - 8 * kotlin.math.exp(-7.0))).toFloat()
    }
    val ease = android.view.animation.PathInterpolator(.2f, .75f, .24f, 1f)
}

internal class Mark(context: Context, dark: Boolean) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val gradient = LinearGradient(13f, 22f, 147f, 117f,
        if (dark) intArrayOf(0xffffffff.toInt(), 0xffd5ddef.toInt(), 0xff818bad.toInt())
        else intArrayOf(0xff343d55.toInt(), 0xff66708d.toInt(), 0xffa2a9c2.toInt()),
        floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
    private val arc = Path().apply { arcTo(24f, 22f, 136f, 134f, 180f, 180f, true) }
    private val measure = android.graphics.PathMeasure(arc, false)
    private val segment = Path()
    private var phase = 1f

    fun reveal() {
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 760
            interpolator = UI.ease
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val scale = minOf(width / 134f, height / 101f)
        canvas.save()
        canvas.translate((width - 134 * scale) / 2 - 13 * scale, (height - 101 * scale) / 2 - 16 * scale)
        canvas.scale(scale, scale)
        paint.shader = gradient
        paint.strokeWidth = 12f
        segment.reset()
        measure.getSegment(0f, measure.length * (phase / .56f).coerceIn(0f, 1f), segment, true)
        canvas.drawPath(segment, paint)
        val line = ((phase - .38f) / .4f).coerceIn(0f, 1f)
        paint.strokeWidth = 10f
        if (line > 0) canvas.drawLine(80 - 62 * line, 96f, 80 + 62 * line, 96f, paint)
        val lower = ((phase - .69f) / .31f).coerceIn(0f, 1f)
        paint.shader = null
        paint.color = 0xff818bad.toInt()
        paint.strokeWidth = 5f
        if (lower > 0) canvas.drawLine(80 - 29.5f * lower, 114.5f, 80 + 29.5f * lower, 114.5f, paint)
        canvas.restore()
    }
}

internal class Symbol(context: Context, private var name: String, private val ink: Int, private var count: String = "", private val opticalSize: Int = 24) : View(context) {
    private companion object {
        val gear = Path().apply {
            repeat(8) { tooth ->
                for ((offset, radius) in listOf(-22.5 to 7.7, -14.0 to 7.7, -9.0 to 10.0, 9.0 to 10.0, 14.0 to 7.7)) {
                    val angle = Math.toRadians(tooth * 45.0 + offset)
                    val x = 12f + (radius * kotlin.math.cos(angle)).toFloat()
                    val y = 12f + (radius * kotlin.math.sin(angle)).toFloat()
                    if (isEmpty) moveTo(x, y) else lineTo(x, y)
                }
            }
            close()
        }
        val folderOutline = Path().apply {
            moveTo(2.5f, 7f)
            quadTo(2.5f, 4f, 5.5f, 4f)
            lineTo(8.2f, 4f)
            cubicTo(10.5f, 4f, 10.4f, 6.8f, 13f, 6.8f)
            lineTo(18.5f, 6.8f)
            quadTo(21.5f, 6.8f, 21.5f, 10f)
            lineTo(21.5f, 16.8f)
            quadTo(21.5f, 20f, 18.3f, 20f)
            lineTo(5.7f, 20f)
            quadTo(2.5f, 20f, 2.5f, 16.8f)
            close()
        }
        val heart = Path().apply {
            moveTo(12f, 20f)
            cubicTo(-6f, 8f, 6f, -1f, 12f, 7f)
            cubicTo(18f, -1f, 30f, 8f, 12f, 20f)
            close()
        }
    }

    fun glyph(value: String) {
        if (name == value) return
        name = value
        invalidate()
    }
    fun updateCount(value: String) { if (value != count) { count = value; invalidate() } }
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = (24 * resources.displayMetrics.density).toInt()
        setMeasuredDimension(
            resolveSize(maxOf(size, suggestedMinimumWidth), widthMeasureSpec),
            resolveSize(maxOf(size, suggestedMinimumHeight), heightMeasureSpec)
        )
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        style = Paint.Style.STROKE
        strokeWidth = 1.65f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        val scale = resources.displayMetrics.density * opticalSize / 24f
        canvas.save()
        canvas.translate((width - 24 * scale) / 2, (height - 24 * scale) / 2)
        canvas.scale(scale, scale)
        fun path(vararg points: Float) {
            val p = Path().apply {
                moveTo(points[0], points[1])
                for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
            }
            canvas.drawPath(p, paint)
        }
        fun round(l: Float, t: Float, r: Float, b: Float, radius: Float) =
            canvas.drawRoundRect(RectF(l, t, r, b), radius, radius, paint)
        when (name) {
            "pageError" -> {
                round(2.5f, 3.5f, 21.5f, 20.5f, 4f)
                path(2.5f, 8f, 21.5f, 8f)
                path(12f, 11.3f, 12f, 14.3f)
                canvas.drawCircle(12f, 17f, .2f, paint)
            }
            "home" -> path(3f, 11f, 12f, 4f, 21f, 11f, 19f, 11f, 19f, 20f, 14f, 20f, 14f, 15f, 10f, 15f, 10f, 20f, 5f, 20f, 5f, 11f, 3f, 11f)
            "new" -> { path(5f, 12f, 19f, 12f); path(12f, 5f, 12f, 19f) }
            "tabs" -> {
                round(3f, 3f, 21f, 21f, 4f)
                if (count.isEmpty()) path(7f, 8f, 17f, 8f)
                paint.style = Paint.Style.FILL
                paint.textSize = 9f
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText(count, 12f, 15.3f, paint)
                paint.style = Paint.Style.STROKE
            }
            "saved" -> path(6f, 4f, 18f, 4f, 18f, 20f, 12f, 16f, 6f, 20f, 6f, 4f)
            "back" -> { path(13f, 6f, 7f, 12f, 13f, 18f); path(7f, 12f, 20f, 12f) }
            "forward" -> { path(11f, 6f, 17f, 12f, 11f, 18f); path(4f, 12f, 17f, 12f) }
            "search" -> { canvas.drawCircle(10f, 10f, 5.5f, paint); path(14f, 14f, 20f, 20f) }
            "folder" -> {
                canvas.drawPath(folderOutline, paint)
                path(3f, 10f, 21f, 10f)
            }
            "code" -> { path(7f, 7f, 2f, 12f, 7f, 17f); path(17f, 7f, 22f, 12f, 17f, 17f); path(14f, 4f, 10f, 20f) }
            "about" -> { canvas.drawCircle(12f, 12f, 9f, paint); path(11f, 11f, 12f, 11f, 12f, 16f, 13f, 16f); canvas.drawPoint(12f, 7.5f, paint) }
            "support" -> canvas.drawPath(heart, paint)
            "close" -> { path(6f, 6f, 18f, 18f); path(18f, 6f, 6f, 18f) }
            "history" -> { canvas.drawCircle(12f, 12f, 8f, paint); path(12f, 7f, 12f, 12f, 16f, 14f) }
            "download" -> { path(12f, 4f, 12f, 15f, 8f, 11f); path(12f, 15f, 16f, 11f); path(5f, 16f, 5f, 20f, 19f, 20f, 19f, 16f) }
            "grid" -> { round(4f, 4f, 10f, 10f, 1.5f); round(14f, 4f, 20f, 10f, 1.5f); round(4f, 14f, 10f, 20f, 1.5f); round(14f, 14f, 20f, 20f, 1.5f) }
            "list" -> { for (y in listOf(6f, 12f, 18f)) { path(8f, y, 20f, y); canvas.drawCircle(4f, y, .55f, paint) } }
            "settings" -> {
                canvas.drawPath(gear, paint)
                canvas.drawCircle(12f, 12f, 3.2f, paint)
            }
            "site" -> { canvas.drawCircle(12f, 12f, 8f, paint); canvas.drawOval(8f, 4f, 16f, 20f, paint); path(5f, 12f, 19f, 12f) }
            "down" -> path(7f, 9f, 12f, 14f, 17f, 9f)
            "selectVisits" -> {
                path(3f, 7f, 5f, 9f, 9f, 5f)
                path(12f, 7f, 21f, 7f)
                path(3f, 16f, 5f, 18f, 9f, 14f)
                path(12f, 16f, 21f, 16f)
            }
            "check" -> path(5f, 12f, 10f, 17f, 19f, 7f)
            "sliders" -> {
                for ((x, y) in listOf(8f to 7f, 16f to 17f)) {
                    canvas.drawLine(3f, y, x - 2.6f, y, paint)
                    canvas.drawCircle(x, y, 2.6f, paint)
                    canvas.drawLine(x + 2.6f, y, 21f, y, paint)
                }
            }
            "theme" -> { canvas.drawCircle(12f, 12f, 8f, paint); path(12f, 4f, 12f, 20f) }
            "motion" -> { path(3f, 13f, 8f, 13f, 11f, 6f, 15f, 18f, 18f, 12f, 21f, 12f) }
            "window" -> { round(3f, 5f, 21f, 19f, 3f); path(3f, 14f, 21f, 14f) }
            "folderAdd" -> {
                val folder = Path().apply {
                    moveTo(9.5f, 19f)
                    lineTo(5.5f, 19f)
                    quadTo(3f, 19f, 3f, 16.5f)
                    lineTo(3f, 7.5f)
                    quadTo(3f, 5f, 5.5f, 5f)
                    lineTo(9f, 5f)
                    lineTo(12f, 8f)
                    lineTo(18.5f, 8f)
                    quadTo(21f, 8f, 21f, 10.5f)
                    lineTo(21f, 12f)
                }
                canvas.drawPath(folder, paint)
                path(13f, 17f, 21f, 17f)
                path(17f, 13f, 17f, 21f)
            }
            "address" -> { round(3f, 6f, 21f, 18f, 4f); path(9f, 12f, 17f, 12f); canvas.drawCircle(6.3f, 12f, .6f, paint) }
            "scroll" -> { path(5f, 5f, 5f, 19f); path(2f, 8f, 5f, 5f, 8f, 8f); path(2f, 16f, 5f, 19f, 8f, 16f); path(12f, 8f, 21f, 8f); path(12f, 12f, 18f, 12f); path(12f, 16f, 20f, 16f) }
            "restore" -> { canvas.drawArc(RectF(4f, 4f, 20f, 20f), -155f, 297f, false, paint); path(4f, 4f, 4f, 10f, 10f, 10f); path(12f, 8f, 12f, 12f, 15f, 14f) }
            "popup" -> { round(3f, 7f, 16f, 20f, 2.5f); path(12f, 4f, 21f, 4f, 21f, 13f); path(21f, 4f, 12f, 13f) }
            "shortcut" -> {
                round(3f, 3f, 11f, 11f, 2.3f)
                round(14f, 3f, 21f, 11f, 2.3f)
                round(3f, 14f, 11f, 21f, 2.3f)
                path(14f, 17.5f, 21f, 17.5f)
                path(17.5f, 14f, 17.5f, 21f)
            }
            "cookie" -> {
                val outline = android.graphics.Path().apply {
                    moveTo(13f, 2.6f)
                    cubicTo(7.4f, 2f, 2.5f, 6.4f, 2.5f, 12f)
                    cubicTo(2.5f, 17.25f, 6.75f, 21.5f, 12f, 21.5f)
                    cubicTo(17.4f, 21.5f, 21.8f, 17f, 21.45f, 11.5f)
                    quadTo(17.6f, 12.1f, 17.1f, 8.1f)
                    quadTo(12.5f, 7.9f, 13f, 2.6f)
                    close()
                }
                canvas.drawPath(outline, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(8.6f, 8.5f, 1.05f, paint)
                canvas.drawCircle(13f, 12f, 1.18f, paint)
                canvas.drawCircle(8f, 14.4f, .95f, paint)
                canvas.drawCircle(14.9f, 16.6f, .95f, paint)
                paint.style = Paint.Style.STROKE
            }
            "shield" -> { path(12f, 3f, 20f, 6f, 19f, 14f, 16f, 18f, 12f, 21f, 8f, 18f, 5f, 14f, 4f, 6f, 12f, 3f); path(8.5f, 12f, 11f, 14.5f, 15.5f, 9.5f) }
            "trash" -> { path(4f, 6f, 20f, 6f); path(9f, 6f, 9f, 3f, 15f, 3f, 15f, 6f); path(6f, 6f, 7f, 20f, 17f, 20f, 18f, 6f); path(10f, 10f, 10f, 16f); path(14f, 10f, 14f, 16f) }
            "archive" -> { round(3f, 4f, 21f, 9f, 1.4f); path(5f, 9f, 5f, 20f, 19f, 20f, 19f, 9f); path(9f, 13f, 15f, 13f) }
            "share" -> { path(8f, 7f, 12f, 3f, 16f, 7f); path(12f, 3f, 12f, 14f); path(7f, 10f, 4f, 10f, 4f, 20f, 20f, 20f, 20f, 10f, 17f, 10f) }
            "copy" -> { round(8f, 8f, 20f, 21f, 2.4f); path(16f, 4f, 4f, 4f, 4f, 17f) }
            "pip" -> { round(2f,4f,22f,20f,3f); round(11f,11f,19f,17f,1f) }
            "desktop" -> { round(3f, 4f, 21f, 16f, 2.5f); path(12f, 16f, 12f, 20f); path(8f, 20f, 16f, 20f) }
            "circle" -> canvas.drawCircle(12f, 12f, 6.5f, paint)
            "up" -> path(6f, 15f, 12f, 9f, 18f, 15f)
            "edit" -> { path(4f, 20f, 5f, 15f, 16f, 4f, 20f, 8f, 9f, 19f, 4f, 20f); path(14f, 6f, 18f, 10f) }
            "language" -> { path(3f, 6f, 14f, 6f); path(8f, 3f, 8f, 6f); path(5f, 10f, 7f, 14f, 12f, 16f); path(12f, 6f, 11f, 12f, 7f, 16f, 3f, 18f); path(12f, 21f, 17f, 10f, 22f, 21f); path(14f, 17f, 20f, 17f) }
            "document" -> { path(6f, 3f, 14f, 3f, 19f, 8f, 19f, 21f, 6f, 21f, 6f, 3f); path(14f, 3f, 14f, 8f, 19f, 8f); path(9f, 12f, 16f, 12f); path(9f, 16f, 15f, 16f) }
            "image" -> { round(3f, 4f, 21f, 20f, 3f); path(4f, 17f, 9f, 12f, 12f, 15f, 16f, 10f, 20f, 15f); canvas.drawCircle(8f, 9f, 1.2f, paint) }
            "media" -> { round(3f, 4f, 21f, 20f, 3f); path(10f, 8.5f, 16f, 12f, 10f, 15.5f, 10f, 8.5f) }
            "chevron" -> path(9f, 6f, 15f, 12f, 9f, 18f)
            "stop" -> { canvas.drawCircle(12f,12f,9f,paint); path(9f,9f,15f,15f);path(9f,15f,15f,9f) }
            "pause" -> { path(9f,6f,9f,18f); path(15f,6f,15f,18f) }
            "resume" -> path(7f,4f,19f,12f,7f,20f,7f,4f)
            "stats" -> { path(5f,19f,5f,13f); path(12f,19f,12f,5f); path(19f,19f,19f,9f) }
            "behind" -> {
                round(3f,8f,16f,21f,3f)
                canvas.drawPath(Path().apply { moveTo(8f,5f);quadTo(8f,3f,11f,3f);lineTo(18f,3f);quadTo(21f,3f,21f,6f);lineTo(21f,13f);quadTo(21f,16f,19f,16f) },paint)
            }
            "incognito" -> {
                path(2f,11f,22f,11f)
                path(5f,11f,7.6f,4f,12f,5.2f,16.4f,4f,19f,11f)
                canvas.drawCircle(6.7f,17f,3.2f,paint)
                canvas.drawCircle(17.3f,17f,3.2f,paint)
                canvas.drawArc(RectF(9.9f,16f,14.1f,19f),190f,160f,false,paint)
            }
            "refresh" -> {
                canvas.drawArc(RectF(4.5f, 4.5f, 19.5f, 19.5f), 8f, 315f, false, paint)
                path(18f, 3.5f, 18f, 7.5f, 14f, 7.5f)
            }
            "lock" -> { round(6f, 10f, 18f, 20f, 2f); canvas.drawArc(RectF(8f, 4f, 16f, 14f), 180f, 180f, false, paint) }
            else -> {
                paint.style = Paint.Style.FILL
                for (x in listOf(6f, 12f, 18f)) canvas.drawCircle(x, 12f, 1.55f, paint)
                paint.style = Paint.Style.STROKE
            }
        }
        canvas.restore()
    }
}

internal class SettingSwitch(
    context: Context,
    private val palette: Palette,
    private val dark: Boolean,
    private val motion: () -> Boolean
) : android.widget.CompoundButton(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = RectF()
    private val modern = (context as? MainActivity)?.modern == true
    private var fraction = 0f
    private var animator: ValueAnimator? = null

    init {
        setButtonDrawable(null as android.graphics.drawable.Drawable?)
        minimumWidth = (48 * resources.displayMetrics.density).toInt()
        minimumHeight = minimumWidth
        gravity = android.view.Gravity.CENTER
        background = focusSurface(Color.TRANSPARENT, 14 * resources.displayMetrics.density, palette.ink)
    }

    override fun getAccessibilityClassName(): CharSequence = "android.widget.Switch"

    override fun setChecked(checked: Boolean) {
        val changed = checked != isChecked
        super.setChecked(checked)
        if (!changed) return
        val destination = if (checked) 1f else 0f
        animator?.cancel()
        if (isAttachedToWindow && motion()) {
            animator = ValueAnimator.ofFloat(fraction, destination).apply {
                duration = UI.control
                interpolator = UI.ease
                addUpdateListener { fraction = it.animatedValue as Float; invalidate() }
                start()
            }
        } else {
            fraction = destination
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        fraction = if (isChecked) 1f else 0f
        super.onDetachedFromWindow()
    }

    override fun performClick(): Boolean {
        performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
        return super.performClick()
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val x = width / 2f
        val y = height / 2f
        if (modern) {
            track.set(x - 21*d,y - 12*d,x + 21*d,y + 12*d)
            paint.color = ColorUtils.blendARGB(if (dark) 0xff464951.toInt() else 0xffc6cad4.toInt(),palette.accent,fraction)
            canvas.drawRoundRect(track,12*d,12*d,paint)
            val cx = x + (fraction * 18 - 9) * d * if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1
            paint.color = 0x32000000
            canvas.drawCircle(cx,y+d,10*d,paint)
            paint.color = if (dark) ColorUtils.blendARGB(Color.WHITE,palette.onAccent,fraction) else Color.WHITE
            canvas.drawCircle(cx,y,9.6f*d,paint)
            return
        }
        track.set(x - 19 * d, y - 11 * d, x + 19 * d, y + 11 * d)
        val off = if (dark) 0xff424652.toInt() else 0xffd8dae1.toInt()
        paint.color = androidx.core.graphics.ColorUtils.blendARGB(off, palette.accent, fraction)
        canvas.drawRoundRect(track, 11 * d, 11 * d, paint)
        val shift = (fraction * 16 - 8) * d * if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1
        paint.color = if (dark && fraction > .7f) 0xff252837.toInt() else Color.WHITE
        canvas.drawCircle(x + shift, y, 8f * d, paint)
    }
}
