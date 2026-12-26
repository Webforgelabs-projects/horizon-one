package app.horizon.one

import android.graphics.*
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import androidx.core.graphics.ColorUtils

internal val MainActivity.modern get() = prefs["interfaceStyle"] == "modern"

internal fun interfacePalette(dark: Boolean, modern: Boolean): Palette {
    val base = Palette.forTheme(dark)
    if (!modern) return base
    return if (dark) base.copy(bg = 0xff101114.toInt(), surface = 0xff202227.toInt(),
        raised = 0xff292c32.toInt(), line = 0xff35383f.toInt(), muted = 0xffadb1bc.toInt(),
        selected = 0xff393e49.toInt())
    else base.copy(bg = 0xffe2e7ef.toInt(), surface = Color.WHITE, raised = 0xfff3f7fc.toInt(),
        line = 0xffc7d0df.toInt(), muted = 0xff606675.toInt(), selected = 0xffc2d1e7.toInt())
}

// Low-contrast vertical falloff keeps wide controls free of diagonal bands.
internal fun daylight(h:Float) = LinearGradient(0f,0f,0f,h,
    0x52ffffff,0x08ffffff,Shader.TileMode.CLAMP)

internal enum class Layer { CARD, LENS, BUTTON, FIELD }

// Shaders belong to the drawable and are rebuilt only when the bounds change.
internal class Surface(
    private val fill: Int, private val radius: Float, private val density: Float,
    private val dark: Boolean, private val layer: Layer, private val border: Int = 0
) : Drawable() {
    private val face = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val feedback = Paint(Paint.ANTI_ALIAS_FLAG)
    private val area = RectF()
    private var focused = false
    private val raised = layer == Layer.BUTTON || layer == Layer.LENS || layer == Layer.FIELD
    override fun onBoundsChange(bounds: Rect) {
        if (bounds.isEmpty) return
        rim.strokeWidth = density * if (border != 0) 1.45f else .85f
        area.set(bounds)
        area.inset(rim.strokeWidth / 2, rim.strokeWidth / 2)
        if (fill == 0) return
        val x = area.right
        val y = area.bottom
        if (!dark && (fill == Color.WHITE || fill == 0xfff3f7fc.toInt())) {
            face.shader = LinearGradient(0f,0f,0f,y,
                0xcffeffff.toInt(),0xa5f7f9fd.toInt(),Shader.TileMode.CLAMP)
        } else if (raised) {
            val top = ColorUtils.blendARGB(fill, Color.WHITE, if (dark) {
                if (raised) .095f else .033f
            } else if (Color.red(fill)<100) .11f else .34f)
            val end = ColorUtils.blendARGB(fill, 0xff68789b.toInt(), if (dark) .025f else if (raised) .095f else .035f)
            face.shader = LinearGradient(0f,0f,x*.32f,y,intArrayOf(top,fill,end),floatArrayOf(0f,.53f,1f),Shader.TileMode.CLAMP)
        }
        else face.color = fill
        val tones = when {
            border != 0 -> intArrayOf(border,border,border,border)
            dark && layer != Layer.CARD -> intArrayOf(0x80ffffff.toInt(),0x17ffffff,0x07ffffff,0x44ffffff)
            dark -> intArrayOf(0x29ffffff,0x12ffffff,0x09ffffff,0x18ffffff)
            else -> intArrayOf(Color.WHITE,0x7089a0c1,0x51617799,0xf5ffffff.toInt())
        }
        rim.shader = if (!dark && border == 0) LinearGradient(0f,0f,0f,y,
            0x28ffffff,0x38566b88,Shader.TileMode.CLAMP)
        else LinearGradient(0f,0f,x*.55f,y,tones,floatArrayOf(0f,.34f,.73f,1f),Shader.TileMode.CLAMP)
    }
    override fun getOutline(outline: Outline) = outline.setRoundRect(bounds,radius)
    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        val focus = android.R.attr.state_focused in state
        if (focused == focus) return false
        focused = focus
        invalidateSelf()
        return true
    }
    override fun draw(canvas: Canvas) {
        if (fill != 0) canvas.drawRoundRect(area,radius,radius,face)
        if (fill != 0) canvas.drawRoundRect(area,radius,radius,rim)
        if (focused) {
            feedback.color = if (dark) 0xffb8c7e9.toInt() else 0xff516589.toInt()
            feedback.strokeWidth = density * 2
            feedback.style = Paint.Style.STROKE
            canvas.drawRoundRect(area,radius,radius,feedback)
            feedback.style = Paint.Style.FILL
        }
    }
    override fun setAlpha(alpha: Int) { face.alpha = alpha; rim.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { face.colorFilter = filter; invalidateSelf() }
    @Deprecated("Legacy drawable opacity")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

internal fun MainActivity.material(fill: Int, radius: Float, border: Int = 0, layer: Layer = Layer.CARD): Drawable =
    if (!modern) shape(fill,radius,border)
    else Surface(fill,radius + dp(4),resources.displayMetrics.density,dark(),layer,if (border == colors.line) 0 else border)

internal fun MainActivity.interactive(fill: Int, radius: Float, ink: Int, border: Int = 0, layer: Layer = Layer.BUTTON): Drawable =
    if (!modern) focusSurface(fill,radius,ink,border)
    else material(fill,if (layer == Layer.FIELD) dp(26).toFloat() else radius,border,layer)

internal fun MainActivity.styleChooser(body: LinearLayout) {
    val row = line()
    body.addView(row,LinearLayout.LayoutParams(if(resources.configuration.screenWidthDp>580) dp(520) else MATCH_PARENT,WRAP_CONTENT).apply {
        gravity = Gravity.CENTER_HORIZONTAL
    })
    for (useModern in listOf(false,true)) {
        val chosen = modern == useModern
        val title = if(useModern) "Liquid Glass" else "Classic"
        val card = line(true).apply {
            setPadding(dp(7),dp(7),dp(7),dp(9))
            background = interactive(colors.surface,dp(17).toFloat(),colors.ink,if(chosen) colors.accent else colors.line)
            isSelected = chosen
            contentDescription = title
            setOnClickListener {
                if (modern != useModern) {
                    change("interfaceStyle",if(useModern) "modern" else "classic")
                    render(configurationChanged = true)
                    if (this@styleChooser.animate()) {
                        pane.alpha = .82f
                        pane.animate().alpha(1f).setDuration(UI.control).setInterpolator(UI.ease).start()
                    }
                }
            }
        }
        val demo = line(true).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            gravity = Gravity.CENTER
            setPadding(dp(7),0,dp(7),0)
            background = shape(interfacePalette(dark(),useModern).bg,dp(12).toFloat())
        }
        val p = interfacePalette(dark(),useModern)
        fun surface(color:Int,r:Int) = if(useModern)
            Surface(color,dp(r).toFloat(),resources.displayMetrics.density,dark(),Layer.LENS)
            else shape(color,dp(r).toFloat(),p.line)
        demo.addView(Mark(this,dark()),dp(30),dp(23))
        spacer(demo,10)
        val field = line().apply { background = surface(p.surface,if(useModern) 15 else 8) }
        field.addView(Symbol(this,"search",p.muted,opticalSize=13),dp(23),dp(25))
        field.addView(View(this),LinearLayout.LayoutParams(0,1,1f))
        field.addView(engineBadge(engineName(),12),dp(24),dp(24))
        demo.addView(field,MATCH_PARENT,dp(25))
        spacer(demo,12)
        val dock = line()
        val bar = line()
        (if(useModern) dock else bar).background = surface(p.surface,14)
        for(key in buttons(LayoutScope.HOME)){
            val item = Symbol(this,actionIcon(key),p.ink,opticalSize=13)
            if(key=="home") item.background = surface(p.selected,12)
            if(key=="tabs") item.updateCount(list(TAB).size.toString())
            bar.addView(item,LinearLayout.LayoutParams(0,dp(23),1f))
        }
        dock.addView(bar,LinearLayout.LayoutParams(0,dp(27),1f))
        dock.addView(Symbol(this,"more",p.ink,opticalSize=13).apply {
            if(!useModern) background = surface(p.surface,14)
        },LinearLayout.LayoutParams(dp(24),dp(26)).apply { marginStart = dp(3) })
        demo.addView(dock,MATCH_PARENT,dp(27))
        card.addView(demo,MATCH_PARENT,dp(124))
        spacer(card,8)
        val caption = line()
        caption.addView(label(title,14f,bold=true).apply { maxLines=2 },LinearLayout.LayoutParams(0,WRAP_CONTENT,1f).apply { marginStart=dp(6) })
        caption.addView(Symbol(this,if(chosen)"check" else "circle",if(chosen) colors.onAccent else colors.muted,opticalSize=15).apply {
            if(chosen) background = shape(colors.accent,dp(11).toFloat())
        },dp(21),dp(21))
        card.addView(caption)
        row.addView(card,LinearLayout.LayoutParams(0,MATCH_PARENT,1f).apply { if(useModern) marginStart=dp(10) })
    }
    spacer(body,20)
}

// The horizon is stationary. Its falloff follows the viewport, not the scroll position.
internal class HorizonLight(private val base:Int, private val accent:Int, private val dark:Boolean) : Drawable() {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val wash = Bitmap.createBitmap(80, 96, Bitmap.Config.ARGB_8888)
    override fun onBoundsChange(bounds:Rect) {
        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        if (width <= 0 || height <= 0) return
        val light = ColorUtils.blendARGB(base,accent,if (dark) .14f else .13f)
        val radial = RadialGradient(width*.48f,height*.26f,minOf(width*.87f,height*.54f),
            intArrayOf(light,ColorUtils.blendARGB(light,base,.53f),base),
            floatArrayOf(0f,.56f,1f),Shader.TileMode.CLAMP)
        Canvas(wash).apply {
            scale(wash.width / width, wash.height / height)
            drawRect(0f, 0f, width, height, Paint().apply { shader = radial })
        }
    }
    override fun draw(canvas:Canvas) = canvas.drawBitmap(wash, null, bounds, paint)
    override fun setAlpha(alpha:Int) { paint.alpha=alpha;invalidateSelf() }
    override fun setColorFilter(filter:ColorFilter?) { paint.colorFilter=filter;invalidateSelf() }
    @Deprecated("Legacy drawable opacity")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
