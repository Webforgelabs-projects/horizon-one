package app.horizon.one

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import android.app.LocaleManager
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import java.text.NumberFormat

internal fun MainActivity.themeName() = when (setting("theme", "system")) {
    "dark" -> b("Dark", "Тёмная")
    "light" -> b("Light", "Светлая")
    else -> b("System", "Системная")
}

internal fun MainActivity.themeOptions() {
    choices(b("Appearance", "Оформление"), listOf(
        "system" to b("System", "Системная"), "light" to b("Light", "Светлая"), "dark" to b("Dark", "Тёмная")
    ), setting("theme", "system"), { mode ->
        preferenceBadge(when (mode) { "system" -> "desktop"; else -> "theme" })
    }) { mode -> if (mode != setting("theme", "system")) { change("theme", mode); render() } }
}

internal fun MainActivity.engineOptions() {
    val values = Address.engines.keys.map { it to it } + ("custom" to b("Custom engine", "Своя поисковая система"))
    val selected = setting("engine", "Google")
    choices(b("Search engine", "Поисковая система"), values, selected, ::engineBadge) { name ->
        if (name != "custom") {
            change("engine", name)
            refreshEngineSelection()
        } else {
            input(b("Search URL template", "Шаблон поискового URL"), "https://example.org/?q={query}", setting("custom", "")) {
                if (it.length > 4096 || !Address.template(it)) notice(b("Use HTTPS and one {query} placeholder", "Укажите HTTPS и один параметр {query}"))
                else {
                    change("custom", it)
                    change("engine", "custom")
                    refreshEngineSelection()
                }
            }
        }
    }
}

private fun MainActivity.preference(
    parent: LinearLayout,
    title: String,
    value: String = "",
    symbol: String,
    key: String? = null,
    action: () -> Unit
) {
    val row = preferenceRow(title, symbol)
    if (value.isNotEmpty() || key != null) {
        val field = label(value, 13f, colors.muted).apply {
            maxWidth = dp((resources.configuration.screenWidthDp * .32).toInt())
            gravity = android.view.Gravity.END
            setPaddingRelative(dp(8), 0, dp(2), 0)
        }
        if (key != null) settingValues[key] = field
        row.addView(field)
    }
    row.addView(Symbol(this, "chevron", colors.muted), LinearLayout.LayoutParams(dp(26), dp(32)))
    row.setOnClickListener { action() }
    addPreference(parent, row)
}

private fun MainActivity.preferenceRow(title: String, symbol: String) = line().apply {
    minimumHeight = dp(52)
    setPaddingRelative(dp(12), dp(5), dp(8), dp(5))
    background = focusSurface(android.graphics.Color.TRANSPARENT, dp(10).toFloat(), colors.ink)
    addView(preferenceBadge(symbol), LinearLayout.LayoutParams(dp(29), dp(29)).apply { marginEnd = dp(10) })
    addView(label(title, 15f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
}

internal fun MainActivity.preferenceBadge(symbol: String): android.view.View {
    val tone = when (symbol) {
        "theme", "motion", "desktop" -> 0xff795dd0.toInt()
        "search", "address", "archive", "restore" -> 0xff347bdb.toInt()
        "tabs", "scroll" -> 0xff586bd3.toInt()
        "popup", "cookie", "shield", "lock" -> 0xff168b99.toInt()
        "download" -> 0xffd47937.toInt()
        "trash" -> 0xffd34f69.toInt()
        "language", "history" -> 0xff5478aa.toInt()
        else -> 0xff627ba0.toInt()
    }
    val tint = if (dark()) androidx.core.graphics.ColorUtils.blendARGB(tone, colors.bg, .06f) else tone
    return android.widget.FrameLayout(this).apply {
        val glyph = Symbol(this@preferenceBadge, symbol, android.graphics.Color.WHITE, opticalSize = 18).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(androidx.core.graphics.ColorUtils.blendARGB(tint, android.graphics.Color.WHITE, .12f), tint)
            ).apply { cornerRadius = dp(8).toFloat() }
        }
        addView(glyph, android.widget.FrameLayout.LayoutParams(dp(29), dp(29), android.view.Gravity.CENTER))
        importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }
}

private fun MainActivity.addPreference(parent: LinearLayout, row: LinearLayout) {
    if (parent.childCount > 0) {
        parent.addView(android.view.View(this).apply {
            setBackgroundColor(colors.line)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { marginStart = dp(51); marginEnd = dp(10) })
    }
    parent.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
}

internal fun MainActivity.settings() {
    val body = scroll()
    body.setBackgroundColor(if (dark()) colors.bg else colors.surface)
    var parent = body
    val navigation = line()
    navigation.addView(icon("back", b("Back", "Назад")) { back() }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = -dp(10) })
    navigation.addView(label(b("Settings", "Настройки"), 27f, bold = true))
    body.addView(navigation)
    spacer(body, 6)
    fun section(name: String) {
        spacer(body, 21)
        addText(body, name, 13f, muted = true, bold = true).apply {
            letterSpacing = .015f
            setPaddingRelative(dp(12), 0, 0, 0)
        }
        spacer(body, 8)
        parent = line(true).apply {
            background = shape(if (dark()) colors.surface else colors.bg, dp(16).toFloat())
            clipToOutline = true
        }
        body.addView(parent, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
    fun settingToggle(name: String, key: String, default: Boolean, symbol: String) {
        val enabled = setting(key, default.toString()) == "true"
        val strip = preferenceRow(name, symbol)
        val toggle = SettingSwitch(this, colors, dark(), ::animate).apply {
            contentDescription = name
            isChecked = enabled
            setOnCheckedChangeListener { _, checked -> change(key, checked.toString()) }
        }
        strip.addView(toggle)
        strip.setOnClickListener { toggle.performClick() }
        addPreference(parent, strip)
    }

    section(b("Browser", "Браузер"))
    preference(parent, b("Search engine", "Поисковая система"), engineName(), "search", key = "engine") { engineOptions() }

    val suggestions = preferenceRow(b("Online suggestions", "Сетевые подсказки"), "search")
    val permission = SettingSwitch(this, colors, dark(), ::animate)
    suggestions.addView(permission)
    val group = parent
    addPreference(group, suggestions)
    val divider = group.getChildAt(group.childCount - 2)
    updateSuggestionSetting = {
        val engine = setting("engine", "Google")
        val visible = if (SearchSuggestions.supports(engine)) android.view.View.VISIBLE else android.view.View.GONE
        suggestions.visibility = visible
        divider.visibility = visible
        permission.contentDescription = b("Online suggestions", "Сетевые подсказки") + " · " + engine
        permission.setOnCheckedChangeListener(null)
        permission.isChecked = setting("suggestions.$engine", "false") == "true"
        permission.setOnCheckedChangeListener { _, enabled ->
            if (!enabled) change("suggestions.$engine", "false")
            else {
                permission.isChecked = false
                confirm(b("Enable suggestions?", "Включить подсказки?"),
                    b("Send partial search queries to $engine while you type. Private tabs are excluded.",
                        "При вводе часть запроса будет отправляться в $engine. В приватных вкладках подсказки отключены."),
                    danger = false) {
                    change("suggestions.$engine", "true")
                    updateSuggestionSetting?.invoke()
                }
            }
        }
    }
    suggestions.setOnClickListener { permission.performClick() }
    updateSuggestionSetting?.invoke()
    preference(parent, b("Default browser", "Браузер по умолчанию"), symbol = "site") { browserRole() }

    section(b("Appearance", "Оформление"))
    preference(parent, b("Theme", "Тема"), themeName(), "theme") { themeOptions() }
    settingToggle(b("Animations", "Анимации"), "animations", true, "motion")
    section(b("Tabs and navigation", "Вкладки и навигация"))
    val top = setting("address", "bottom") == "top"
    preference(parent, b("Address bar", "Адресная строка"), if (top) b("Top", "Сверху") else b("Bottom", "Снизу"), "address", key = "address") {
        choices(b("Address bar", "Адресная строка"), listOf(
            "top" to b("Top", "Сверху"), "bottom" to b("Bottom", "Снизу")
        ), setting("address", "bottom"), { preferenceBadge("address") }) { value ->
            change("address", value)
            setSettingValue("address", if (value == "top") b("Top", "Сверху") else b("Bottom", "Снизу"))
        }
    }
    settingToggle(b("Hide controls when scrolling", "Скрывать панель при прокрутке"), "autoHide", true, "scroll")

    preference(parent, b("Tab limit", "Лимит вкладок"), tabLimit().toString(), "tabs", key = "tabLimit") {
        val values = TabCreationPolicy.limits.map { it.toString() to it.toString() }
        choices(b("Tab limit", "Лимит вкладок"), values, tabLimit().toString(), { preferenceBadge("tabs") }) { value ->
            change("tabLimit", value)
            setSettingValue("tabLimit", value)
        }
    }
    settingToggle(b("Reopen the last active tab", "Открывать последнюю активную вкладку"), "restore", true, "restore")

    section(b("Privacy and security", "Приватность и безопасность"))
    settingToggle(b("Allow site pop-ups", "Разрешить всплывающие окна сайтов"), "popups", false, "popup")
    val cookieNames = mapOf(
        "firstParty" to b("Allow first-party cookies only", "Разрешать только собственные cookies сайтов"),
        "block" to b("Block all cookies", "Блокировать все cookies")
    )
    fun cookieSummary(policy: String) = if (policy == "block") b("Blocked", "Запрещены")
        else b("First-party only", "Без сторонних")
    preference(parent, b("Cookies", "Файлы cookie"), cookieSummary(setting("cookies", "firstParty")), "cookie", key = "cookies") {
        choices(b("Cookies", "Файлы cookie"), cookieNames.toList(), setting("cookies", "firstParty"),
            { preferenceBadge("cookie") }) { policy ->
            change("cookies", policy)
            browser.applyCookiePolicy(policy)
            setSettingValue("cookies", cookieSummary(policy))
        }
    }
    preference(parent, b("Site permissions", "Разрешения сайтов"), symbol = "shield") { sitePermissions() }
    section(b("History and data", "История и данные"))
    val limit = setting("historyLimit", "1000").toInt()
    preference(parent, b("History limit", "Лимит истории"), limitName(limit), "history", key = "historyLimit") { chooseHistoryLimit(setting("historyLimit", "1000").toInt()) }
    val historyCount = addText(parent, "", 13f, muted = true).apply { setPaddingRelative(dp(49), dp(4), dp(8), 0) }
    settingValues["historyCount"] = historyCount
    refreshHistoryCount()
    spacer(parent, 8)
    preference(parent, b("Clear history", "Очистить историю"), symbol = "trash") {
        confirm(b("Clear all browsing history?", "Очистить всю историю посещений?"), "") {
            db({ store.clearHistory() }) { refreshHistoryCount() }
        }
    }

    preference(parent, b("Clear site data", "Очистить данные сайтов"), symbol = "trash") {
        confirm(b("Clear all site data?", "Очистить все данные сайтов?"), b("Open tabs and bookmarks are kept.", "Открытые вкладки и закладки сохранятся.")) {
            if (!browser.completeClearAvailable()) {
                notice(b("Update Android System WebView to clear all site data", "Обновите Android System WebView для полной очистки данных сайтов"))
            } else runCatching {
                browser.clearSiteData { notice(b("Site data cleared", "Данные сайтов очищены")) }
            }.onFailure { notice(b("Could not clear site data", "Не удалось очистить данные сайтов")) }
        }
    }
    preference(parent, b("Clear browser cache", "Очистить кэш браузера"), symbol = "site") {
        if (browser.clearCache()) notice(b("Cache cleared", "Кэш очищен"))
        else notice(b("Could not clear cache", "Не удалось очистить кэш"))
    }

    preference(parent, b("Import bookmarks", "Импортировать закладки"), "HTML", "download") { importBookmarks() }
    preference(parent, b("Export bookmarks", "Экспортировать закладки"), "HTML", "share") { exportBookmarks() }

    section(b("Downloads", "Загрузки"))
    preference(parent, b("Open downloads", "Открыть загрузки"), symbol = "download") { go("downloads") }

    section(b("Backups", "Резервное копирование"))
    preference(parent, b("Create backup", "Создать резервную копию"), symbol = "archive") { backupOptions() }
    preference(parent, b("Restore backup", "Восстановить резервную копию"), symbol = "restore") { restoreBackup() }
    section(b("Advanced", "Дополнительно"))
    val language = when (setting("language", "system")) {
        "en" -> "English"
        "ru" -> "Русский"
        else -> b("System", "Системный")
    }
    preference(parent, b("Language", "Язык"), language, "language") {
        choices(b("Language", "Язык"),
            listOf("system" to b("System", "Системный"), "en" to "English", "ru" to "Русский"),
            setting("language", "system"), { preferenceBadge("language") }) { code ->
            if (code != setting("language", "system")) {
                change("language", code)
                if (Build.VERSION.SDK_INT >= 33) getSystemService(LocaleManager::class.java).applicationLocales =
                    if (code == "system") LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(code)
                render()
            }
        }
    }

    spacer(body, 24)
    parent = line(true).apply {
        background = shape(if (dark()) colors.surface else colors.bg, dp(16).toFloat())
    }
    body.addView(parent, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    preference(parent, b("About", "О приложении"), symbol = "about") { go("about") }
}

internal fun MainActivity.about() {
    val body = scroll()
    body.setBackgroundColor(if (dark()) colors.bg else colors.surface)
    heading(body, b("About", "О приложении"))
    val center = android.view.Gravity.CENTER
    val info = line(true).apply { gravity = center }
    body.addView(info, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    spacer(info, 10)
    info.addView(android.widget.ImageView(this).apply {
        setImageDrawable(applicationInfo.loadIcon(packageManager))
        importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }, LinearLayout.LayoutParams(dp(76), dp(76)))
    spacer(info, 10)
    addText(info, "Horizon One", 25f, bold = true).gravity = center
    spacer(info, 4)
    addText(info, "Beyond the ordinary.", 15f, muted = true).gravity = center
    spacer(info, 10)
    val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
    addText(info, "Webforgelabs · $version", 13f, muted = true).gravity = center
    fun group() = line(true).also {
        spacer(body, 24)
        it.background = shape(if (dark()) colors.surface else colors.bg, dp(16).toFloat())
        body.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
    val links = group()
    val website = "https://horizon-one1.netlify.app/"
    val repository = "https://github.com/Webforgelabs-projects/horizon-one"
    fun link(title: String, glyph: String, url: String) {
        preference(links, title, symbol = glyph) { newTab(url) }
    }
    link(b("Website", "Официальный сайт"), "site", website)
    link(b("Source code", "Исходный код"), "code", repository)
    link(b("Report an issue", "Сообщить о проблеме"), "edit", "$repository/issues")
    link(b("Support Horizon One", "Поддержать проект"), "support", website + "support")
    val legal = group()
    preference(legal, b("Privacy", "Приватность"), symbol = "shield") {
        val box = line(true)
        box.setPaddingRelative(dp(12), dp(6), dp(12), dp(14))
        informationSection(box, b("On this device", "На устройстве"),
            b("You can clear history and site data in Settings.",
                "Историю и данные сайтов можно очистить в настройках."))
        spacer(box, 20)
        informationSection(box, b("Search and browsing", "Поиск и сайты"),
            b("Searches go to your selected provider. Private tabs do not hide your activity from websites or network operators.",
                "Запросы получает выбранная поисковая система. Приватные вкладки не скрывают действия от сайтов и оператора связи."))
        showSheet(b("Privacy", "Приватность"), box)
    }
    fun license(title: String, vararg files: String) {
        val box = line(true)
        box.setPaddingRelative(dp(12), dp(8), dp(12), dp(16))
        files.forEach { file ->
            val content = assets.open(file).bufferedReader().use { it.readText() }
            addText(box, content, 14f).apply {
                setLineSpacing(dp(3).toFloat(), 1f)
                setTextIsSelectable(true)
            }
            spacer(box, 16)
        }
        showSheet(title, box)
    }
    preference(legal, b("License", "Лицензия"), "AGPL-3.0-only", "about") {
        license("AGPL-3.0-only", "AGPL-3.0.txt")
    }
    val notices = b("Third-party licenses", "Лицензии компонентов")
    preference(legal, notices, symbol = "code") {
        license(notices, "THIRD-PARTY-NOTICES.md", "APACHE-2.0.txt", "JSOUP-MIT.txt")
    }
}

private fun MainActivity.limitName(limit: Int): String = when (limit) {
    0 -> b("Do not save", "Не сохранять")
    -1 -> b("Unlimited", "Без ограничений")
    else -> NumberFormat.getIntegerInstance().format(limit)
}

private fun MainActivity.refreshHistoryCount() {
    db({ store.count() }) { count ->
        val formatted = NumberFormat.getIntegerInstance().format(count)
        setSettingValue("historyCount", b("Saved visits: $formatted", "Сохранено посещений: $formatted"))
    }
}

private fun MainActivity.chooseHistoryLimit(old: Int) {
    choices(b("History limit", "Лимит истории"), limits.map { it.toString() to limitName(it) },
        old.toString(), { preferenceBadge("history") }) { selected ->
        val limit = selected.toInt()
        if (limit != old) db({ store.count() }) { count ->
            fun save() {
                db({ store.setLimit(limit) }) {
                    prefs["historyLimit"] = limit.toString()
                    setSettingValue("historyLimit", limitName(limit))
                    refreshHistoryCount()
                }
            }
            if (limit >= 0 && count > limit) {
                val drop = count - limit
                confirm(b("Reduce history limit?", "Уменьшить лимит истории?"),
                    b("Oldest visits to remove: $drop", "Будет удалено старых посещений: $drop"), yes = ::save)
            } else save()
        }
    }
}

private fun MainActivity.sitePermissions() {
    val box = line(true)
    empty(box, b("Site access is temporary", "Доступ для сайтов временный"),
        b("Camera, microphone and location ask before use.", "Камера, микрофон и местоположение требуют подтверждения."))
    spacer(box, 8)
    row(box, b("Android app permissions", "Разрешения приложения Android")) {
        launch(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }
    showSheet(b("Site permissions", "Разрешения сайтов"), box)
}

private fun MainActivity.backupOptions() {
    val body = line(true)
    addText(body, b("Save tabs, folders, bookmarks, shortcuts and settings to a file you choose.",
        "Сохраните вкладки, папки, закладки, ярлыки и настройки в выбранный файл."), 14f, muted = true)
    spacer(body, 8)
    addText(body, b("Passwords, cookies and private tabs are excluded.",
        "Пароли, cookies и приватные вкладки в копию не входят."), 13f, muted = true)
    spacer(body, 8)
    val history = android.widget.CheckBox(this).apply {
        text = b("Include browsing history", "Включить историю посещений")
        setTextColor(colors.ink)
        minHeight = dp(48)
    }
    body.addView(history, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    val secret = field(b("Password (optional)", "Пароль (необязательно)"), secret = true)
    body.addView(secret, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    spacer(body, 8)
    addText(body, b("You’ll need the password to restore an encrypted backup.", "Для восстановления зашифрованной копии понадобится пароль."), 14f, muted = true)
    spacer(body, 12)
    body.addView(button(b("Choose location", "Выбрать расположение"), true) {
        val password = CharArray(secret.length()) { secret.text[it] }
        val includeHistory = history.isChecked
        secret.text.clear()
        sheet?.dismiss()
        pick(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, "Horizon-One.horizon")) { result ->
            val uri = result?.data
            if (uri == null) { password.fill('\u0000'); return@pick }
            db({
                try {
                    runCatching {
                        requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { Backup.write(it, store, includeHistory, password) }
                    }.isSuccess
                } finally { password.fill('\u0000') }
            }) { success ->
                notice(if (success) b("Backup saved", "Копия сохранена") else b("Could not save the backup", "Не удалось сохранить копию"))
            }
        }
    }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    showSheet(b("Create backup", "Создать резервную копию"), body)
}

private fun MainActivity.restoreBackup() {
    pick(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")) { result ->
        val uri = result?.data ?: return@pick
        db({
            runCatching { requireNotNull(contentResolver.openInputStream(uri)).use { Backup.readHeader(it, 8).decodeToString() == "HORIZONE" } }.getOrNull()
        }) { encrypted ->
            when (encrypted) {
                true -> input(b("Encrypted backup", "Зашифрованная копия"), b("Backup password", "Пароль копии"), "", true) { restoreFile(uri, it.toCharArray()) }
                false -> restoreFile(uri, CharArray(0))
                null -> notice(b("Could not open the backup", "Не удалось открыть копию"))
            }
        }
    }
}

private fun MainActivity.restoreFile(uri: Uri, password: CharArray) {
    db({
        try { runCatching { requireNotNull(contentResolver.openInputStream(uri)).use { Backup.read(it, password) } }.getOrNull() }
        finally { password.fill('\u0000') }
    }) { backup ->
        if (backup == null) {
            notice(b("Invalid backup or incorrect password", "Некорректная копия или неверный пароль"))
            return@db
        }
        fun apply(replace: Boolean) {
            val live = if (replace) list(TAB).map(Entry::id) else emptyList()
            db({ store.restore(backup, replace) }) {
                live.forEach(browser::close)
                if (replace) { active = null; change("active", "") }
                reload {
                    if (Build.VERSION.SDK_INT >= 33) {
                        val language = setting("language", "system")
                        getSystemService(LocaleManager::class.java).applicationLocales = if (language == "system") LocaleList.getEmptyLocaleList()
                            else LocaleList.forLanguageTags(language)
                    }
                    browser.applyCookiePolicy(setting("cookies", "firstParty"))
                    render()
                    notice(b("Backup restored", "Копия восстановлена"))
                }
            }
        }
        options(b("Restore backup", "Восстановить резервную копию"), listOf(
            b("Merge browsing data", "Объединить данные браузера") to { apply(false) },
            b("Replace browsing data", "Заменить данные браузера") to {
                confirm(b("Replace existing browsing data?", "Заменить существующие данные браузера?"),
                    b("This replaces tabs, folders, bookmarks, shortcuts, and settings in the backup.", "Будут заменены вкладки, папки, закладки, ярлыки и настройки из копии.")) { apply(true) }
            }
        ))
    }
}
