package app.horizon.one

import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar

internal data class HomeLayout(val name: Boolean, val slogan: Boolean, val shortcuts: Boolean, val folders: Boolean)

internal enum class HomeTemplate(val title: String) {
    CLASSIC("Classic"), MINIMAL("Minimal"), CUSTOM("Custom");

    val key get() = title.lowercase()

    fun layout(read: (String, String) -> String): HomeLayout = when (this) {
        CLASSIC -> HomeLayout(true, true, true, true)
        MINIMAL -> HomeLayout(false, false, false, false)
        CUSTOM -> {
            fun visible(key: String) = read("home.custom.$key", customDefault(key)) == "true"
            HomeLayout(visible("name"), visible("slogan"), visible("shortcuts"), visible("folders"))
        }
    }
}

private fun customDefault(key: String) = (key == "shortcuts" || key == "folders").toString()

private fun MainActivity.template() = HomeTemplate.entries.firstOrNull {
    it.key == setting("home.template", "classic")
} ?: HomeTemplate.CLASSIC

internal fun MainActivity.homeLayout() = template().layout(::setting)

internal fun MainActivity.personalization() {
    val body = scroll()
    heading(body, b("Personalization", "Персонализация"))
    val cards = line()
    val previews = mutableListOf<HomeImage>()
    val section = line(true)
    val config = resources.configuration
    val cardWidth = maxOf(99, (88 * config.fontScale).toInt())
    val room = config.screenWidthDp - 2 * UI.gutter
    val narrow = room < 3 * cardWidth + 16
    if (narrow) {
        body.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(cards)
        }, MATCH_PARENT, WRAP_CONTENT)
    } else {
        body.addView(cards, LinearLayout.LayoutParams(dp(minOf(room, 480)), WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
    }
    val options = HomeTemplate.entries
    val initial = template()
    val elements = listOf(Triple("name", "address", b("Browser name", "Название браузера")),
        Triple("slogan", "edit", b("Tagline", "Слоган")),
        Triple("shortcuts", "shortcut", b("Shortcuts", "Ярлыки")),
        Triple("folders", "folder", b("Spaces", "Пространства")))
    for ((key) in elements) {
        val pref = "home.custom.$key"
        if (setting(pref, "").isNotEmpty()) continue
        val other = if (initial == HomeTemplate.MINIMAL) "classic" else "minimal"
        val old = setting("home.${initial.key}.$key", setting("home.$other.$key", ""))
        if (old.isNotEmpty()) change(pref, old)
    }
    val customPreview = HomePreview(this, HomeTemplate.CUSTOM)
    val checks = mutableListOf<View>()
    fun select(selected: HomeTemplate) {
        for ((index, mode) in options.withIndex()) {
            val card = cards.getChildAt(index)
            val active = mode == selected
            card.isSelected = active
            card.background = focusSurface(colors.surface, dp(17).toFloat(), colors.ink,
                if (active) colors.accent else colors.line)
            checks[index].visibility = if (active) View.VISIBLE else View.INVISIBLE
        }
        section.visibility = if (selected == HomeTemplate.CUSTOM) View.VISIBLE else View.GONE
    }
    for (mode in options) {
        val card = line(true).apply {
            setPadding(dp(5), dp(5), dp(5), dp(5))
            contentDescription = mode.title
            setOnClickListener {
                if (mode != template()) {
                    change("home.template", mode.key)
                    select(mode)
                    if (this@personalization.animate()) checks[mode.ordinal].apply {
                        animate().cancel()
                        alpha = 0f
                        animate().alpha(1f).setDuration(UI.control).start()
                    }
                }
            }
        }
        val preview = if (mode == HomeTemplate.CUSTOM) customPreview else HomePreview(this, mode)
        preview.photo?.let(previews::add)
        card.addView(preview, MATCH_PARENT, WRAP_CONTENT)
        val footer = line().apply {
            setPadding(dp(5), dp(5), dp(3), 0)
            minimumHeight = dp(34)
        }
        footer.addView(label(mode.title, 13f, bold = true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val check = Symbol(this, "check", colors.accent, opticalSize = 16)
        checks.add(check)
        footer.addView(check, dp(17), dp(17))
        card.addView(footer)
        cards.addView(card, LinearLayout.LayoutParams(if (narrow) dp(cardWidth) else 0,
            WRAP_CONTENT, if (narrow) 0f else 1f).apply { if (mode.ordinal > 0) marginStart = dp(8) })
        if (narrow && mode == initial) card.post { card.requestRectangleOnScreen(android.graphics.Rect(0, 0, card.width, card.height), true) }
    }
    select(initial)
    spacer(body, 20)
    addText(body, b("Background", "Фон"), 15f, muted = true, bold = true)
    row(body, b("Choose image", "Выбрать изображение"), symbol = "image") { chooseWallpaper() }
    if (previews.isNotEmpty()) {
        val controls = listOf("zoom" to b("Zoom", "Масштаб"), "x" to b("Horizontal", "По горизонтали"),
            "y" to b("Vertical", "По вертикали"), "dim" to b("Dimming", "Затемнение"), "blur" to b("Blur", "Размытие"))
        for ((key, title) in controls) {
            val strip = line()
            strip.addView(label(title, 14f), LinearLayout.LayoutParams(0, WRAP_CONTENT, .43f))
            val slider = SeekBar(this).apply {
                contentDescription = title
                progressTintList = ColorStateList.valueOf(colors.accent)
                thumbTintList = progressTintList
                progress = previews.first().values.getValue(key)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    var dragging = false
                    override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
                    override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                        if (!user) return
                        previews.forEach { it.adjust(key, value) }
                        if (!dragging) change("home.$key", value.toString())
                    }
                    override fun onStopTrackingTouch(bar: SeekBar) {
                        dragging = false
                        change("home.$key", bar.progress.toString())
                    }
                })
            }
            strip.addView(slider, LinearLayout.LayoutParams(0, dp(48), .57f))
            body.addView(strip)
        }
        row(body, b("Use default background", "Стандартный фон"), symbol = "restore") {
            resetHomeImage()
            render()
        }
    }
    body.addView(section)
    spacer(section, 14)
    addText(section, b("Page elements", "Элементы страницы"), 15f, muted = true, bold = true)
    val group = line(true)
    section.addView(group)
    for ((key, glyph, title) in elements) {
        val pref = "home.custom.$key"
        val strip = preferenceRow(title, glyph)
        val toggle = SettingSwitch(this, colors, dark(), ::animate).apply {
            contentDescription = title
            isChecked = setting(pref, customDefault(key)) == "true"
            setOnCheckedChangeListener { _, checked ->
                change(pref, checked.toString())
                customPreview.refresh()
            }
        }
        strip.addView(toggle)
        strip.setOnClickListener { toggle.performClick() }
        addPreference(group, strip)
    }
    spacer(body, 16)
    row(body, b("Restore defaults", "Восстановить оформление"), symbol = "restore") {
        resetHomeImage()
        change("home.template", "classic")
        for ((key) in elements) {
            change("home.custom.$key", customDefault(key))
        }
        render()
    }
}


// Measure the same views as Home in a portrait viewport, then scale only their drawing.
private class HomePreview(private val host: MainActivity, private val mode: HomeTemplate) : FrameLayout(host) {
    private val config = resources.configuration
    private val logicalWidth = minOf(config.screenWidthDp, config.screenHeightDp).coerceIn(320, 440)
    private val logicalHeight = maxOf(config.screenWidthDp, config.screenHeightDp).coerceIn(
        logicalWidth * 18 / 10, logicalWidth * 22 / 10)
    private val page = host.line(true)
    val photo = host.bindWallpaper(this)

    init {
        background = shape(host.colors.bg, host.dp(12).toFloat())
        clipToOutline = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        addView(page, MATCH_PARENT, MATCH_PARENT)
        refresh()
        val dock = host.line().apply {
            setPadding(host.dp(16), 0, host.dp(16), host.dp(10))
        }
        val bar = host.line()
        val size = host.dp(UI.navigation)
        val radius = size / 2f
        bar.background = shape(host.colors.surface, radius, host.colors.line)
        for (icon in listOf("home", "new", "tabs", "saved")) {
            val symbol = Symbol(host, icon, host.colors.ink, opticalSize = 28)
            if (icon == "home") symbol.background = shape(if (host.dark()) 0x22ffffff else 0x11000000, radius)
            if (icon == "tabs") symbol.updateCount(host.list(TAB).size.coerceAtMost(99).toString())
            bar.addView(symbol, LinearLayout.LayoutParams(0, size - host.dp(6), 1f))
        }
        dock.addView(bar, LinearLayout.LayoutParams(0, size, 1f))
        dock.addView(Symbol(host, "more", host.colors.ink, opticalSize = 28).apply {
            background = shape(host.colors.surface, radius, host.colors.line)
        }, LinearLayout.LayoutParams(size, size).apply { marginStart = host.dp(8) })
        addView(dock, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
    }

    fun refresh() {
        page.removeAllViews()
        page.gravity = Gravity.TOP
        page.setPadding(host.dp(UI.gutter), host.dp(16), host.dp(UI.gutter), host.dp(UI.navigation + 36))
        host.populateHome(page, mode.layout(host::setting), logicalWidth, logicalHeight, preview = true)
    }

    override fun dispatchTouchEvent(event: android.view.MotionEvent) = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        super.onMeasure(MeasureSpec.makeMeasureSpec(host.dp(logicalWidth), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(host.dp(logicalHeight), MeasureSpec.EXACTLY))
        setMeasuredDimension(w, w * logicalHeight / logicalWidth)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, 0, 0, host.dp(logicalWidth), host.dp(logicalHeight))
    }

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        val state = canvas.save()
        canvas.scale(width.toFloat() / host.dp(logicalWidth), height.toFloat() / host.dp(logicalHeight))
        super.dispatchDraw(canvas)
        canvas.restoreToCount(state)
    }
}
