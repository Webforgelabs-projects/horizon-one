package app.horizon.one

import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT

internal enum class LayoutScope(val key: String, val defaults: List<String>) {
    HOME("nav.home", listOf("home", "new", "tabs", "saved")),
    WEB("nav.web", listOf("back", "forward", "search", "new", "tabs"));

    val available = (defaults + listOf("home", "saved", "history", "download", "settings", "private")).distinct()
    private fun valid(keys: List<String>) = keys.size == defaults.size && keys.distinct().size == keys.size &&
        "tabs" in keys && available.containsAll(keys)

    fun decode(value: String) = value.split(",").takeIf(::valid) ?: defaults

    fun swap(keys: List<String>, from: String, to: String): List<String> {
        if (!valid(keys) || from !in available || to !in available) return keys
        return keys.map { when (it) { from -> to; to -> from; else -> it } }.takeIf(::valid) ?: keys
    }
}

internal fun MainActivity.buttons(scope: LayoutScope) = scope.decode(setting(scope.key, ""))

internal fun MainActivity.actionName(key: String) = when (key) {
    "home" -> b("Home", "Главная")
    "saved" -> b("Bookmarks", "Закладки")
    "tabs" -> b("Tabs", "Вкладки")
    "new" -> b("New tab", "Новая вкладка")
    "back" -> b("Back", "Назад")
    "forward" -> b("Forward", "Вперёд")
    "search" -> b("Search or edit address", "Поиск или изменение адреса")
    "history" -> b("History", "История")
    "download" -> b("Downloads", "Загрузки")
    "private" -> b("New incognito tab", "Новая вкладка инкогнито")
    else -> b("Settings", "Настройки")
}

internal fun actionIcon(key: String) = if (key == "private") "incognito" else key

private data class ButtonDrag(val source: String, val parent: View)

internal fun MainActivity.navigationEditor() {
    val body = scroll()
    heading(body, b("Navigation actions", "Действия панели"))
    val switches = line()
    body.addView(switches)
    spacer(body, 12)
    addText(body, b("Hold and drag to swap actions, or tap to choose a replacement. Tabs stays on the bar.",
        "Удерживайте и перетащите действие или нажмите для замены. Вкладки остаются на панели."), 14f, muted = true)
    var revision = 0
    val area = line(true)
    body.addView(area)
    fun draw(scope: LayoutScope) {
        val version = ++revision
        area.removeAllViews()
        switches.removeAllViews()
        for (mode in LayoutScope.entries) {
            switches.addView(button(if (mode == LayoutScope.HOME) b("Home", "Главная") else b("Websites", "Сайты"),
                scope == mode) { draw(mode) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                if (mode == LayoutScope.WEB) marginStart = dp(8)
            })
        }
        val keys = buttons(scope)
        fun exchange(a: String, c: String) {
            if (version != revision || !area.isAttachedToWindow || keys != buttons(scope)) return
            val result = scope.swap(keys, a, c)
            if (keys == result) return
            change(scope.key, result.joinToString(","))
            draw(scope)
        }
        fun bind(view: View, key: String) {
            view.transitionName = "nav-$key"
            view.setOnClickListener {
                val targets = scope.available.filter { scope.swap(keys, key, it) != keys }
                choices(actionName(key), targets.map { it to actionName(it) }, "",
                    { Symbol(this, actionIcon(it), colors.ink) }) { exchange(key, it) }
            }
            view.setOnLongClickListener {
                it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                val glyph = Symbol(this, actionIcon(key), colors.ink, opticalSize = 24).apply {
                    background = material(colors.surface, dp(24).toFloat(), colors.accent)
                    layout(0, 0, dp(48), dp(48))
                }
                it.startDragAndDrop(null, View.DragShadowBuilder(glyph), ButtonDrag(key, area), 0)
            }
            view.setOnDragListener { target, event ->
                val state = event.localState as? ButtonDrag ?: return@setOnDragListener false
                if (state.parent !== area || version != revision) return@setOnDragListener false
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> return@setOnDragListener scope.swap(keys, state.source, key) != keys
                    DragEvent.ACTION_DRAG_ENTERED -> {
                        target.foreground = shape(androidx.core.graphics.ColorUtils.setAlphaComponent(colors.accent, 48), dp(22).toFloat(), colors.accent)
                        if (animate()) target.animate().scaleX(.94f).scaleY(.94f).setDuration(100).start()
                    }
                    DragEvent.ACTION_DROP -> {
                        target.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                        target.foreground = null
                        target.animate().cancel()
                        target.scaleX = 1f
                        target.scaleY = 1f
                        area.post {
                            if (version == revision && area.isAttachedToWindow && animate() &&
                                key in keys && state.source in keys) {
                                android.transition.TransitionManager.endTransitions(area)
                                android.transition.TransitionManager.beginDelayedTransition(area,
                                    android.transition.ChangeBounds().apply { duration = UI.control; interpolator = UI.ease })
                            }
                            exchange(state.source, key)
                        }
                    }
                    DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                        target.foreground = null
                        target.animate().cancel()
                        target.scaleX = 1f
                        target.scaleY = 1f
                    }
                }
                true
            }
        }
        spacer(area, 18)
        val strip = line()
        val bar = line()
        val size = if (scope == LayoutScope.HOME) UI.navigation else 48
        (if (modern) strip else bar).background = material(colors.surface, dp(size / 2).toFloat(), colors.line)
        for (key in keys) {
            val action = icon(actionIcon(key), actionName(key), opticalSize = if (size == 48) 24 else 28) {}
            bind(action, key)
            bar.addView(action, LinearLayout.LayoutParams(0, dp(size), 1f))
        }
        strip.addView(bar, LinearLayout.LayoutParams(0, dp(size), 1f))
        strip.addView(Symbol(this, "more", colors.muted).apply {
            if (!modern) background = material(colors.surface, dp(size / 2).toFloat(), colors.line)
        }, LinearLayout.LayoutParams(dp(size), dp(size)).apply { marginStart = dp(8) })
        area.addView(strip, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        spacer(area, 20)
        addText(area, b("Menu", "Меню"), 15f, muted = true, bold = true)
        val extra = line(true).apply {
            background = material(colors.surface, dp(16).toFloat(), colors.line)
            clipToOutline = true
        }
        spacer(area, 8)
        area.addView(extra)
        for (key in scope.available - keys.toSet()) {
            val row = preferenceRow(actionName(key), actionIcon(key))
            row.addView(Symbol(this, "sliders", colors.muted, opticalSize = 16), dp(28), dp(32))
            bind(row, key)
            addPreference(extra, row)
        }
        spacer(area, 12)
        row(area, b("Restore defaults", "Восстановить по умолчанию"), symbol = "restore") {
            change(scope.key, "")
            draw(scope)
        }
    }
    draw(LayoutScope.HOME)
}
