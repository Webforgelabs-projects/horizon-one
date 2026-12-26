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
    fun group(parent: LinearLayout): LinearLayout = line(true).also {
        it.background = material(colors.surface, dp(16).toFloat(), colors.line)
        it.clipToOutline = true
        parent.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
    heading(body, b("Personalization", "Персонализация"))
    fun sectionTitle(en: String, ru: String) {
        addText(body, b(en, ru), 13f, muted = true, bold = true).apply {
            letterSpacing = .015f
            setPaddingRelative(dp(12), 0, 0, 0)
        }
        spacer(body, 8)
    }
    sectionTitle("Interface style", "Стиль интерфейса")
    styleChooser(body)
    sectionTitle("Appearance", "Внешний вид")
    preference(group(body), b("Theme", "Тема"), themeName(), "theme") { themeOptions() }
    spacer(body, 20)
    sectionTitle("Homepage style", "Стиль домашней страницы")
    val cards = line()
    val previews = mutableListOf<HomeImage>()
    val section = line(true)
    val config = resources.configuration
    val cardWidth = maxOf(100, 38 + (58 * config.fontScale).toInt())
    val room = config.screenWidthDp - 2 * UI.gutter
    val narrow = room < 3 * cardWidth + 16
    if (narrow) {
        body.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(cards)
        }, MATCH_PARENT, WRAP_CONTENT)
    } else {
        body.addView(cards, LinearLayout.LayoutParams(if (room > 480) dp(480) else MATCH_PARENT, WRAP_CONTENT).apply {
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
            card.background = interactive(colors.surface, dp(17).toFloat(), colors.ink,
                if (active) colors.accent else colors.line)
            checks[index].animate().cancel()
            checks[index].alpha = 1f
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
    spacer(body, 12)
    val position = b("Search bar position", "Положение строки поиска")
    val positions = listOf("top" to b("Top", "Сверху"), "bottom" to b("Bottom", "Снизу"))
    preference(group(body), position, positions[if (bottomSearch()) 1 else 0].second, "search") {
        choices(position, positions, setting("home.position", "top")) {
            change("home.position", it)
            render()
        }
    }
    spacer(body, 20)
    sectionTitle("Wallpaper", "Обои")
    val wallpaper = group(body)
    preference(wallpaper, b("Choose image", "Выбрать изображение"), symbol = "image") { chooseWallpaper() }
    if (previews.isNotEmpty()) {
        val controls = listOf("zoom" to b("Zoom", "Масштаб"), "x" to b("Horizontal", "По горизонтали"),
            "y" to b("Vertical", "По вертикали"), "dim" to b("Dimming", "Затемнение"), "blur" to b("Blur", "Размытие"))
        for ((key, title) in controls) {
            val strip = line().apply { setPaddingRelative(dp(12), 0, dp(4), 0) }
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
            wallpaper.addView(strip)
        }
        preference(wallpaper, b("Use default background", "Стандартный фон"), symbol = "restore") {
            resetHomeImage()
            render()
        }
    }
    body.addView(section)
    spacer(section, 20)
    addText(section, b("Page elements", "Элементы страницы"), 13f, muted = true, bold = true).setPaddingRelative(dp(12), 0, 0, 0)
    spacer(section, 8)
    val elementsGroup = group(section)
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
        addPreference(elementsGroup, strip)
    }
    spacer(body, 20)
    sectionTitle("Navigation", "Навигация")
    preference(group(body), b("Navigation actions", "Действия навигационной панели"), symbol = "sliders") { go("navigation") }
    spacer(body, 12)
    preference(group(body), b("Restore defaults", "Восстановить оформление"), symbol = "restore") {
        resetHomeImage()
        change("home.template", "classic")
        change("home.position", "top")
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
    private val viewport = FrameLayout(host).apply {
        pivotX = 0f
        pivotY = 0f
    }
    val photo = host.bindWallpaper(viewport)

    init {
        background = shape(host.colors.bg, host.dp(12).toFloat())
        if (host.modern) viewport.background = HorizonLight(host.colors.bg,host.colors.accent,host.dark())
        clipToOutline = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        addView(viewport, LayoutParams(host.dp(logicalWidth), host.dp(logicalHeight)))
        viewport.addView(page, LayoutParams(MATCH_PARENT, MATCH_PARENT).apply {
            if (host.bottomSearch()) bottomMargin = host.dp(UI.navigation + UI.search + 32)
        })
        if (host.bottomSearch()) viewport.addView(host.bottomSearchView(true), host.bottomSearchParams())
        refresh()
        val dock = host.line().apply {
            setPadding(host.dp(16), 0, host.dp(16), host.dp(10))
        }
        val bar = host.line()
        val size = host.dp(UI.navigation)
        val radius = size / 2f
        val strip = if (host.modern) host.line() else dock
        (if (host.modern) strip else bar).background = host.material(host.colors.surface, radius, host.colors.line)
        for (key in host.buttons(LayoutScope.HOME)) {
            val icon = actionIcon(key)
            val symbol = Symbol(host, icon, host.colors.ink, opticalSize = 28)
            if (icon == "home") symbol.background = shape(if (host.dark()) 0x22ffffff else 0x11000000, radius)
            if (icon == "tabs") symbol.updateCount(host.list(TAB).size.coerceAtMost(99).toString())
            bar.addView(symbol, LinearLayout.LayoutParams(0, size - host.dp(6), 1f))
        }
        if (host.modern) dock.addView(strip,LinearLayout.LayoutParams(MATCH_PARENT,size))
        strip.addView(bar, LinearLayout.LayoutParams(0, size, 1f))
        strip.addView(Symbol(host, "more", host.colors.ink, opticalSize = 28).apply {
            if (!host.modern) background = shape(host.colors.surface, radius, host.colors.line)
        }, LinearLayout.LayoutParams(size, size).apply { marginStart = host.dp(8) })
        viewport.addView(dock, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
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
        val h = w * logicalHeight / logicalWidth
        viewport.measure(MeasureSpec.makeMeasureSpec(host.dp(logicalWidth), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(host.dp(logicalHeight), MeasureSpec.EXACTLY))
        viewport.scaleX = w.toFloat() / viewport.measuredWidth
        viewport.scaleY = h.toFloat() / viewport.measuredHeight
        setMeasuredDimension(w, h)
    }
}
