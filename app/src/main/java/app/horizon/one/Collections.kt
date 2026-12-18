package app.horizon.one

import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal fun MainActivity.filter(parent: LinearLayout, hint: String, initial: String = searchText, apply: (String) -> Unit): EditText {
    val field = field(hint, initial)
    field.onTextChanged(apply)
    val pill = line().apply { background = shape(colors.surface, dp(24).toFloat(), colors.line) }
    pill.addView(Symbol(this, "search", colors.muted), LinearLayout.LayoutParams(dp(44), dp(48)))
    field.background = null
    field.setPadding(0, dp(8), dp(12), dp(8))
    pill.addView(field, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    parent.addView(pill, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    spacer(parent, 10)
    return field
}

private fun EditText.onTextChanged(change: (String) -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = change(s.toString())
        override fun afterTextChanged(s: Editable?) = Unit
    })
}

private fun Entry.matches(text: String) = title.contains(text, true) || url.contains(text, true)
private fun MainActivity.name(item: Entry) = pageLabel(item.title, item.url).ifEmpty { b("New tab", "Новая вкладка") }

internal fun MainActivity.tabList() {
    val body = scroll()
    fun items() = if (privateMode) privates else list(TAB)
    val header = line()
    header.addView(label(b("Tabs", "Вкладки"), 28f, bold = true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    val createFolder = icon("folderAdd", b("New folder", "Новая папка")) { renameFolder(null, TAB_FOLDER) }
    header.addView(createFolder)
    val compact = setting("tabLayout", "grid") == "list"
    header.addView(icon(if (compact) "grid" else "list", if (compact) b("Grid view", "Сетка") else b("List view", "Список")) {
        change("tabLayout", if (compact) "grid" else "list"); render()
    })
    body.addView(header)
    spacer(body, 10)

    val modes = android.widget.FrameLayout(this).apply {
        background = shape(colors.surface, dp(15).toFloat())
    }
    val marker = View(this).apply {
        background = shape(colors.raised, dp(12).toFloat(), colors.line)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    modes.addView(marker, android.widget.FrameLayout.LayoutParams(0, dp(38), android.view.Gravity.CENTER_VERTICAL))
    val segments = line()
    val labels = listOf(b("Regular", "Обычные"), b("Private", "Приватные"))
    val results = line(true)
    lateinit var search: EditText
    var modeChanged = false
    fun update(moving: Boolean = false) {
        createFolder.visibility = if (privateMode) View.GONE else View.VISIBLE
        segments.getChildAt(0).isSelected = !privateMode
        segments.getChildAt(1).isSelected = privateMode
        val segment = segments.getChildAt(if (privateMode) 1 else 0)
        if (segment.width > 0) {
            val markerWidth = (segment.width - dp(8)).coerceAtLeast(1)
            if (marker.layoutParams.width != markerWidth) marker.layoutParams = marker.layoutParams.apply { width = markerWidth }
            val destination = segment.left + dp(4).toFloat()
            marker.animate().cancel()
            if (moving && animate()) marker.animate().translationX(destination).setDuration(UI.indicator).setInterpolator(UI.spring).start()
            else marker.translationX = destination
        }
    }
    fun refresh(moving: Boolean = false) {
        if (moving && animate()) {
            android.transition.TransitionManager.beginDelayedTransition(results,
                android.transition.TransitionSet().apply {
                    addTransition(android.transition.ChangeBounds())
                    duration = UI.control
                    interpolator = UI.ease
                })
        }
        populateTabs(results, items(), moving)
    }
    labels.forEachIndexed { index, title ->
        val mode = index == 1
        segments.addView(label(title, 14f, bold = true).apply {
            gravity = android.view.Gravity.CENTER
            minimumHeight = dp(UI.touch)
            foreground = focusSurface(android.graphics.Color.TRANSPARENT, dp(13).toFloat(), colors.ink)
            setOnClickListener {
                if (mode == privateMode || mode && !allowPrivate()) return@setOnClickListener
                privateMode = mode
                currentFolder = ""
                selected.clear()
                selecting = false
                modeChanged = true
                searchText = ""
                search.setText("")
                update(moving = true)
                refresh()
                updateTabMode()
                updateTabSelection?.invoke()
                if (this@tabList.animate()) {
                    results.animate().cancel()
                    results.translationX = dp(if (mode) 12 else -12).toFloat()
                    results.animate().translationX(0f).setDuration(UI.control).setInterpolator(UI.ease).start()
                }
                modeChanged = false
            }
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }
    modes.addView(segments, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    segments.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ -> if (right - left != oldRight - oldLeft) update() }
    body.addView(modes)
    spacer(body, 9)
    header.addView(icon("more", b("Tab actions", "Действия с вкладками")) {
        val actions = mutableListOf(
            MenuAction(b("New tab", "Новая вкладка"), "new") { newTab(folder = currentFolder) },
            MenuAction(b("Select tabs", "Выбрать вкладки"), "check") { selecting = !selecting; selected.clear(); updateTabSelection?.invoke() }
        )
        if (!privateMode) {
            actions += MenuAction(b("New folder", "Новая папка"), "folderAdd") { renameFolder(null, TAB_FOLDER) }
        }
        if (items().isNotEmpty()) actions += MenuAction(b("Close all tabs", "Закрыть все вкладки"), "trash", danger = true) {
            confirm(b("Close all tabs?", "Закрыть все вкладки?"), tabCountLabel(items().size)) {
                closeTabs(items().map { it.id }.toSet())
            }
        }
        contextActions(b("Tabs", "Вкладки"), actions)
    })
    val tools = line().apply { background = shape(colors.surface, dp(14).toFloat()) }
    val counter = label("", 15f, bold = true).apply { setPaddingRelative(dp(12), 0, 0, 0) }
    tools.addView(counter, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    tools.addView(icon("check", b("Select all tabs", "Выбрать все вкладки")) {
        selected.addAll(items().filter { it.matches(searchText) && (currentFolder.isBlank() || it.folder == currentFolder) }.map(Entry::id))
        updateTabSelection?.invoke()
    })
    tools.addView(icon("more", b("Tab actions", "Действия с вкладками")) {
        val ids = selected.toSet()
        if (ids.isEmpty()) notice(b("Select a tab first", "Сначала выберите вкладку"))
        else {
            val operations = mutableListOf(MenuAction(b("Close selected", "Закрыть выбранные"), "trash", danger = true) {
                confirm(b("Close selected tabs?", "Закрыть выбранные вкладки?"), "") {
                    selecting = false
                    selected.clear()
                    closeTabs(ids)
                }
            })
            if (!privateMode) operations += MenuAction(b("Move selected", "Переместить выбранные"), "folder") { moveEntries(items().filter { it.id in ids }, TAB_FOLDER) }
            contextActions(b("Selected tabs", "Выбранные вкладки"), operations)
        }
    })
    tools.addView(icon("close", b("Cancel selection", "Отменить выбор")) {
        selecting = false
        selected.clear()
        updateTabSelection?.invoke()
    })
    body.addView(tools, 1)
    val scroller = body.parent as android.widget.ScrollView
    tools.translationZ = dp(2).toFloat()
    scroller.setOnScrollChangeListener { _, _, y, _, _ -> tools.translationY = y.toFloat() }
    updateTabSelection = {
        header.visibility = if (selecting) View.GONE else View.VISIBLE
        tools.visibility = if (selecting) View.VISIBLE else View.GONE
        counter.text = b("${selected.size} selected", "Выбрано: ${selected.size}")
        fun paint(view: View) {
            val binding = view.tag as? TabBinding
            if (binding != null) binding.update()
            else if (view is android.view.ViewGroup) for (i in 0 until view.childCount) paint(view.getChildAt(i))
        }
        paint(results)
    }
    updateTabSelection?.invoke()
    if (currentFolder.isNotEmpty()) row(body, b("All folders", "Все папки"), symbol = "back") { currentFolder = ""; render() }
    search = filter(body, b("Search tabs", "Поиск вкладок")) { searchText = it; if (!modeChanged) refresh() }
    body.addView(results)
    tabDrops(body, results)
    update()
    refresh()
    refreshTabs = {
        if (results.isAttachedToWindow) {
            refresh(moving = true)
            updateTabMode()
            updateTabSelection?.invoke()
        }
    }
}

private fun MainActivity.populateTabs(target: LinearLayout, items: List<Entry>, moving: Boolean) {
    val reusable = mutableMapOf<String, LinearLayout>()
    fun collect(view: View) {
        val binding = view.tag as? TabBinding
        if (binding != null && view is LinearLayout) reusable[binding.entry.id] = view
        else if (view is android.view.ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i))
    }
    if (moving) collect(target)
    target.removeAllViews()
    val folderRows = if (privateMode) emptyList() else list(TAB_FOLDER).sortedBy(Entry::order)
    val rows = items.sortedBy(Entry::order).filter { it.matches(searchText) && (currentFolder.isEmpty() || it.folder == currentFolder) }
    val grouped = rows.groupBy(Entry::folder)
    val totals = items.groupingBy(Entry::folder).eachCount()
    val openFolders = folderRows.filter { folder ->
        (currentFolder.isEmpty() || folder.id == currentFolder) &&
            (searchText.isBlank() || folder.title.contains(searchText, true) || folder.id in grouped)
    }
    if (rows.isEmpty() && openFolders.isEmpty()) {
        val searching = searchText.isNotBlank()
        empty(target, when {
            searching -> b("No matching tabs", "Нет подходящих вкладок")
            privateMode -> b("No private tabs", "Нет приватных вкладок")
            else -> b("No tabs yet", "Пока нет вкладок")
        }, if (searching) b("Try a different title or address.", "Попробуйте другое название или адрес.") else "", "window")
        if (!searching) target.addView(button(b("New tab", "Новая вкладка")) { newTab(folder = currentFolder) },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = android.view.Gravity.CENTER })
    }
    val unfiled = if (currentFolder.isEmpty()) rows.filter { it.folder.isEmpty() } else emptyList()
    if (openFolders.isNotEmpty() && currentFolder.isEmpty()) {
        addText(target, b("Folders", "Папки"), 13f, muted = true, bold = true)
        spacer(target, 8)
    }
    openFolders.forEach { folder ->
        val children = grouped[folder.id].orEmpty()
        val isCollapsed = folder.id in collapsed && searchText.isEmpty() && currentFolder.isEmpty()
        val group = line().apply {
            background = focusSurface(colors.surface, dp(14).toFloat(), colors.ink)
            setPaddingRelative(dp(6), 0, 0, 0)
        }
        group.transitionName = "drop-${folder.id}"
        group.minimumHeight = dp(58)
        group.addView(folderMark(), LinearLayout.LayoutParams(dp(36), dp(36)).apply {
            marginStart = dp(4)
            marginEnd = dp(10)
        })
        group.addView(label(folder.title, 15f, bold = true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        group.addView(label((totals[folder.id] ?: 0).toString(), 13f, colors.muted))
        val contents = android.widget.FrameLayout(this)
        val cards = line(true)
        contents.addView(cards, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        var populated = false
        var folding: android.animation.ValueAnimator? = null
        fun populate() {
            if (populated) return
            populated = true
            tabCards(cards, children, reusable)
            row(cards, b("New tab in folder", "Новая вкладка в папке"), symbol = "new") { newTab(folder = folder.id) }
        }
        val arrow = icon("down", b("Expand folder", "Развернуть папку")) {}
        fun setExpanded(expanded: Boolean, animateChange: Boolean) {
            if (expanded) collapsed.remove(folder.id) else collapsed.add(folder.id)
            arrow.animate().cancel()
            val angle = if (expanded) 0f else -90f
            if (animateChange && animate()) arrow.animate().rotation(angle).setDuration(UI.control).setInterpolator(UI.ease).start()
            else arrow.rotation = angle
            arrow.contentDescription = if (expanded) b("Collapse folder", "Свернуть папку") else b("Expand folder", "Развернуть папку")
            val from = if (contents.visibility == View.VISIBLE) {
                contents.layoutParams.height.takeIf { it >= 0 } ?: contents.height
            } else 0
            folding?.removeAllListeners()
            folding?.cancel()
            folding = null
            if (expanded) populate()
            fun finish() {
                cards.layoutParams.height = WRAP_CONTENT
                contents.alpha = 1f
                contents.layoutParams = contents.layoutParams.apply { height = WRAP_CONTENT }
                contents.visibility = if (expanded) View.VISIBLE else View.GONE
            }
            if (!animateChange || !animate() || target.width <= 0) {
                finish()
                return
            }
            val to = if (expanded) {
                cards.measure(View.MeasureSpec.makeMeasureSpec(target.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                cards.measuredHeight
            } else 0
            val fullHeight = maxOf(from, to, cards.measuredHeight, 1)
            cards.layoutParams.height = fullHeight
            contents.visibility = View.VISIBLE
            contents.clipChildren = true
            folding = android.animation.ValueAnimator.ofInt(from, to).apply {
                duration = UI.control
                interpolator = UI.ease
                val full = fullHeight
                addUpdateListener {
                    val height = it.animatedValue as Int
                    contents.alpha = .35f + .65f * height / full
                    contents.layoutParams.height = height
                    contents.requestLayout()
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) { folding = null; finish() }
                })
                start()
            }
        }
        if (currentFolder.isEmpty() && searchText.isEmpty()) {
            arrow.setOnClickListener { setExpanded(folder.id in collapsed, true) }
            group.setOnClickListener { setExpanded(folder.id in collapsed, true) }
            group.addView(arrow)
        }
        group.addView(icon("more", b("Folder actions", "Действия с папкой")) { folderOptions(folder, TAB, TAB_FOLDER) })
        target.addView(group)
        spacer(target, 7)
        target.addView(contents, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        contents.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                folding?.removeAllListeners()
                folding?.cancel()
                folding = null
            }
        })
        if (!isCollapsed) populate()
        contents.visibility = if (isCollapsed) View.GONE else View.VISIBLE
        arrow.rotation = if (isCollapsed) -90f else 0f
        arrow.contentDescription = if (isCollapsed) b("Expand folder", "Развернуть папку") else b("Collapse folder", "Свернуть папку")
        spacer(target, 6)
    }
    if (unfiled.isNotEmpty()) {
        if (openFolders.isNotEmpty()) {
            spacer(target, 12)
            addText(target, b("Other tabs", "Другие вкладки"), 13f, muted = true, bold = true)
            spacer(target, 8)
        }
        tabCards(target, unfiled, reusable)
    }
    reusable.clear()
}

private fun MainActivity.tabCards(parent: LinearLayout, items: List<Entry>, reusable: MutableMap<String, LinearLayout>) {
    val compact = setting("tabLayout", "grid") == "list"
    val columns = if (compact || resources.configuration.screenWidthDp < 320) 1 else 2
    grid(parent, items, columns, gap = 10) { item ->
        val cached = reusable.remove(item.id)
        val binding = cached?.tag as? TabBinding
        if (cached != null && binding != null && binding.current == (active == item.id) &&
            binding.entry.copy(order = item.order) == item) {
            (cached.parent as? android.view.ViewGroup)?.removeView(cached)
            cached.animate().cancel()
            cached.translationX = 0f
            cached.translationY = 0f
            cached.alpha = 1f
            cached
        } else tabCard(item, compact)
    }
}

private class TabBinding(val entry: Entry, val current: Boolean, val update: () -> Unit)

private fun MainActivity.tabCard(item: Entry, compact: Boolean): LinearLayout {
    val private = privateMode
    val chosen = item.id in selected
    val title = name(item)
    fun open() {
        if (!selecting) openTab(item.id)
        else {
            if (!selected.add(item.id)) selected.remove(item.id)
            updateTabSelection?.invoke()
        }
    }
    fun actions() {
        val menu = mutableListOf(
            MenuAction(b("Select tab", "Выбрать вкладку"), "check") {
                selecting = true
                selected.add(item.id)
                updateTabSelection?.invoke()
            },
            MenuAction(b("Duplicate tab", "Дублировать вкладку"), "copy") { newTab(item.url, item.folder, private) },
            MenuAction(b("Close tab", "Закрыть вкладку"), "close", danger = true) { closeTab(item.id) }
        )
        if (!private) menu += listOf(
            MenuAction(b("Move to folder", "Переместить в папку"), "folder", 1) { moveEntries(listOf(item), TAB_FOLDER) },
            MenuAction(b("Move up", "Переместить выше"), "up", 1) { reorder(item, -1) },
            MenuAction(b("Move down", "Переместить ниже"), "down", 1) { reorder(item, 1) }
        )
        contextActions(title, menu)
    }
    val current = active == item.id
    val card = line(true).apply {
        transitionName = "tab-${item.id}"
        background = focusSurface(if (chosen || current) colors.selected else colors.surface, dp(16).toFloat(), colors.ink,
            if (current) colors.accent else colors.line)
        setPadding(dp(8), 0, dp(8), dp(if (compact) 0 else 4))
        isSelected = current || chosen
        setOnClickListener { open() }
    }
    dragTab(card, item) { anchorMenu(card); actions() }
    card.setAccessibilityDelegate(object : View.AccessibilityDelegate() {
        override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean {
            if (action == android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK) {
                actions()
                return true
            }
            return super.performAccessibilityAction(host, action, args)
        }
    })
    val header = line()
    val favicon = if (private) Symbol(this, "lock", colors.privateTint, opticalSize = 17) else siteIconView(item.url, 24)
    header.addView(favicon, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(7) })
    val titleBox = line(true)
    addText(titleBox, title, 13f, bold = true).apply {
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val domain = if (item.url.isNotEmpty()) displayAddress(item.url) else if (private) b("Private tab", "Приватная вкладка") else b("Start page", "Стартовая страница")
    if (compact) addText(titleBox, domain, 11f, muted = true).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
    header.addView(titleBox, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    val close = icon(if (selecting && chosen) "check" else if (selecting) "circle" else "close",
        if (selecting) b("Select tab", "Выбрать вкладку") else b("Close tab", "Закрыть вкладку")) {
        if (selecting) open() else {
            card.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
            closeTab(item.id)
        }
    }
    card.tag = TabBinding(item, current) {
        val checked = item.id in selected
        card.isSelected = current || checked
        card.background = focusSurface(if (checked || current) colors.selected else colors.surface,
            dp(16).toFloat(), colors.ink, if (checked || current) colors.accent else colors.line)
        close.glyph(if (!selecting) "close" else if (checked) "check" else "circle")
        close.contentDescription = if (selecting) b("Select tab", "Выбрать вкладку") else b("Close tab", "Закрыть вкладку")
    }
    header.addView(close, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = -dp(6) })
    val font = resources.configuration.fontScale.coerceAtLeast(1f)
    card.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, dp(maxOf(48, ((if (compact) 32 else 23) * font).toInt() + 10))))
    if (!compact) {
        val image = if (private) null else previews[item.id]
        val preview = android.widget.FrameLayout(this).apply {
            transitionName = "preview-${item.id}"
            background = shape(colors.raised, dp(10).toFloat())
            clipToOutline = true
        }
        if (image != null) {
            preview.addView(android.widget.ImageView(this).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                setImageBitmap(image)
            }, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        } else {
            val mark = if (private) Symbol(this, "lock", colors.privateTint) else Mark(this, dark())
            preview.addView(mark, android.widget.FrameLayout.LayoutParams(dp(42), dp(32), android.view.Gravity.CENTER))
        }
        card.addView(preview, LinearLayout.LayoutParams(MATCH_PARENT, dp(100)))
        card.addView(label(domain, 11f, colors.muted).apply {
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(2), 0, dp(2), 0)
        }, LinearLayout.LayoutParams(MATCH_PARENT, dp(maxOf(27, (15 * font).toInt() + 8))))
    }
    return card
}

internal fun MainActivity.renameFolder(folder: Entry?, kind: String) {
    input(if (folder == null) b("New folder", "Новая папка") else b("Rename folder", "Переименовать папку"), b("Folder name", "Название папки"), folder?.title.orEmpty()) {
        if (it.isBlank()) return@input
        put((folder ?: Entry(kind)).copy(title = it.trim().take(4096)))
        render()
    }
}

private fun MainActivity.folderOptions(folder: Entry, memberKind: String, folderKind: String) {
    val isTab = memberKind == TAB
    val menu = mutableListOf(
        MenuAction(b("Rename folder", "Переименовать папку"), "edit") { renameFolder(folder, folderKind) },
        MenuAction(b("Move up", "Переместить выше"), "up") { reorder(folder, -1) },
        MenuAction(b("Move down", "Переместить ниже"), "down") { reorder(folder, 1) },
        MenuAction(b("Delete folder", "Удалить папку"), "trash", danger = true) {
            val members = list(memberKind).filter { it.folder == folder.id }
            fun removeFolder(delete: Boolean) {
                list(folderKind).removeAll { it.id == folder.id }
                val storage = list(memberKind)
                if (delete) {
                    members.forEach { browser.close(it.id); previews.remove(it.id); storage.remove(it) }
                    if (active in members.map(Entry::id)) { active = null; change("active", "") }
                } else members.forEach { storage[storage.indexOf(it)] = it.copy(folder = "") }
                if (currentFolder == folder.id) currentFolder = ""
                db({ store.removeFolder(folder, members, delete) })
                render()
            }
            contextActions(b("Delete this folder?", "Удалить эту папку?"), listOf(
                MenuAction(b("Delete folder, keep contents", "Удалить папку и сохранить содержимое"), "folder", danger = true) { removeFolder(false) },
                MenuAction(b("Delete folder and contents", "Удалить папку с содержимым"), "trash", danger = true) { removeFolder(true) },
                MenuAction(b("Cancel", "Отмена"), "close") {}
            ))
        }
    )
    if (isTab) menu.add(0, MenuAction(b("New tab in folder", "Новая вкладка в папке"), "new") { newTab(folder = folder.id) })
    contextActions(folder.title, menu)
}

private fun MainActivity.moveEntries(items: List<Entry>, folderKind: String) {
    fun move(id: String) {
        val changed = items.map { it.copy(folder = id, order = System.currentTimeMillis()) }
        changed.forEach { item ->
            val target = list(item.kind)
            target[target.indexOfFirst { it.id == item.id }] = item
        }
        db({ store.putAll(changed) })
        selected.clear()
        selecting = false
        if (folderKind == TAB_FOLDER && refreshTabs != null) refreshTabs?.invoke() else render()
    }
    options(b("Move to folder", "Переместить в папку"),
        listOf(b("No folder", "Без папки") to { move("") }) + list(folderKind).sortedBy(Entry::order).map { folder ->
            folder.title to { move(folder.id) }
        })
}

private fun MainActivity.reorder(item: Entry, direction: Int) {
    val others = list(item.kind).filter { it.folder == item.folder }.sortedWith(compareBy(Entry::order, Entry::id)).toMutableList()
    val index = others.indexOfFirst { it.id == item.id }
    val to = index + direction
    if (index < 0 || to !in others.indices) return
    java.util.Collections.swap(others, index, to)
    val updated = others.mapIndexed { position, entry -> entry.copy(order = position.toLong()) }
    val byId = updated.associateBy(Entry::id)
    val collection = list(item.kind)
    collection.replaceAll { byId[it.id] ?: it }
    db({ store.putAll(updated) })
    render()
}

internal fun MainActivity.editShortcut(shortcut: Entry?) {
    editLink(shortcut ?: Entry(SHORTCUT), b("Shortcut", "Ярлык")) { render() }
}

internal fun MainActivity.shortcutOptions(shortcut: Entry) {
    contextActions(shortcut.title, listOf(
        MenuAction(b("Edit", "Редактировать"), "edit") { editShortcut(shortcut) },
        MenuAction(b("Move up", "Переместить выше"), "up") { reorder(shortcut, -1) },
        MenuAction(b("Move down", "Переместить ниже"), "down") { reorder(shortcut, 1) },
        MenuAction(b("Delete", "Удалить"), "trash", danger = true) { remove(shortcut); render() }
    ))
}

internal fun MainActivity.editBookmark(bookmark: Entry?, page: Entry? = null) {
    val record = bookmark ?: Entry(BOOKMARK, folder = if (screen == "saved") currentFolder else "", title = page?.title.orEmpty(), url = page?.url.orEmpty())
    editLink(record, b("Bookmark", "Закладка")) {
        if (screen == "saved") render() else notice(b("Bookmark saved", "Закладка сохранена"))
    }
}

internal fun MainActivity.addPageShortcut(page: Entry) {
    val title = pageLabel(page.title, page.url).ifEmpty { displayAddress(page.url) }
    editLink(Entry(SHORTCUT, title = title, url = page.url), b("Add shortcut", "Добавить ярлык"), true) {
        notice(b("Shortcut added", "Ярлык добавлен"))
    }
}

internal fun shortcutKey(url: String): String = runCatching {
    val uri = java.net.URI(url)
    val origin = uri.scheme.lowercase() + "://" + uri.rawAuthority.lowercase()
    origin + uri.rawPath.ifEmpty { "/" } + uri.rawQuery?.let { "?$it" }.orEmpty() +
        uri.rawFragment?.let { "#$it" }.orEmpty()
}.getOrDefault(url)

private fun MainActivity.editLink(item: Entry, label: String, fromPage: Boolean = false, after: () -> Unit) {
    val box = line(true)
    if (fromPage) {
        box.addView(siteIconView(item.url, 48), LinearLayout.LayoutParams(dp(48), dp(48)).apply {
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(12)
        })
    }
    val title = field(b("Name", "Название"), item.title)
    val address = field(b("Web address", "Адрес сайта"), item.url)
    box.addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    spacer(box, 8)
    box.addView(address, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    spacer(box, 12)
    val actions = line()
    if (fromPage) actions.addView(button(b("Cancel", "Отмена")) { sheet?.dismiss() },
        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
    actions.addView(button(if (fromPage) b("Add", "Добавить") else b("Save", "Сохранить"), true) {
        val value = address.text.toString().trim()
        val url = Address.web(value) ?: Address.web("https://$value")
        if (url == null || url.length > 32768) {
            address.error = b("Enter a valid web address", "Введите корректный адрес")
            return@button
        }
        if (item.kind == SHORTCUT) {
            val key = shortcutKey(url)
            if (list(SHORTCUT).any { it.id != item.id && shortcutKey(it.url) == key }) {
                address.error = b("Shortcut already exists", "Такой ярлык уже есть")
                return@button
            }
        }
        val name = title.text.toString().trim().ifEmpty { displayAddress(url) }.take(4096)
        put(item.copy(title = name, url = url))
        sheet?.dismiss()
        after()
    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    box.addView(actions, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    showSheet(label, box)
}

internal fun MainActivity.bookmarkList() {
    val parent = scroll()
    val head = line()
    head.addView(label(b("Bookmarks", "Закладки"), 26f, bold = true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    head.addView(icon("new", b("Add bookmark", "Добавить закладку")) { editBookmark(null) })
    parent.addView(head)
    spacer(parent, 10)
    val actions = listOf(
        MenuAction(b("Add bookmark", "Добавить закладку"), "saved") { editBookmark(null) },
        MenuAction(b("New folder", "Новая папка"), "folderAdd") { renameFolder(null, BOOKMARK_FOLDER) },
        MenuAction(b("Select bookmarks", "Выбрать закладки"), "check") { selecting = !selecting; selected.clear(); render() },
        MenuAction(b("Import HTML", "Импорт HTML"), "download") { importBookmarks() },
        MenuAction(b("Export HTML", "Экспорт HTML"), "share") { exportBookmarks() }
    )
    head.addView(icon("more", b("Bookmark actions", "Действия с закладками")) { contextActions(b("Bookmarks", "Закладки"), actions) })
    if (selecting) row(parent, b("Select all bookmarks", "Выбрать все закладки"), symbol = "check") {
        selected.addAll(list(BOOKMARK).filter { it.matches(searchText) && (it.folder == currentFolder || currentFolder.isEmpty() && searchText.isNotEmpty()) }.map(Entry::id))
        render()
    }
    if (selecting) row(parent, b("Apply to selected bookmarks", "Действия с выбранными закладками")) {
        val items = list(BOOKMARK).filter { it.id in selected }
        if (items.isNotEmpty()) contextActions(b("Selected bookmarks", "Выбранные закладки"), listOf(
            MenuAction(b("Move selected", "Переместить выбранные"), "folder") { moveEntries(items, BOOKMARK_FOLDER) },
            MenuAction(b("Delete selected", "Удалить выбранные"), "trash", danger = true) {
                confirm(b("Delete selected bookmarks?", "Удалить выбранные закладки?"), "") {
                    items.forEach(::remove)
                    selected.clear()
                    selecting = false
                    render()
                }
            }
        ))
    }
    val results = line(true)
    if (currentFolder.isNotEmpty()) row(parent, b("All folders", "Все папки"), symbol = "back") { currentFolder = ""; render() }
    filter(parent, b("Search bookmarks", "Поиск закладок")) { searchText = it; populateBookmarks(results) }
    parent.addView(results)
    populateBookmarks(results)
}

private fun MainActivity.populateBookmarks(target: LinearLayout) {
    target.removeAllViews()
    val folders = list(BOOKMARK_FOLDER).sortedBy(Entry::order)
    val items = list(BOOKMARK).sortedBy(Entry::order).filter { it.matches(searchText) && (currentFolder.isEmpty() || it.folder == currentFolder) }
    val visibleFolders = if (currentFolder.isNotEmpty()) emptyList()
        else folders.filter { searchText.isEmpty() || it.title.contains(searchText, true) }
    if (visibleFolders.isEmpty() && items.isEmpty()) {
        val searching = searchText.isNotBlank()
        empty(target, if (searching) b("No matching bookmarks", "Нет подходящих закладок") else b("No bookmarks here", "Здесь пока нет закладок"),
            if (searching) b("Try a different title or address.", "Попробуйте другое название или адрес.")
            else b("Save a page to find it here later.", "Сохраните страницу, чтобы вернуться к ней позже."), "saved")
    }
    if (currentFolder.isEmpty()) {
        visibleFolders.forEach { folder ->
            row(target, folder.title, list(BOOKMARK).count { it.folder == folder.id }.toString(), "folder", menu = { folderOptions(folder, BOOKMARK, BOOKMARK_FOLDER) }) {
                currentFolder = folder.id
                render()
            }
        }
    }
    items.filter { currentFolder.isNotEmpty() || searchText.isNotEmpty() || it.folder.isEmpty() }.forEach { item ->
        val card = row(target, pageLabel(item.title, item.url), displayAddress(item.url), "saved", favicon = item.url,
            menu = {
                contextActions(item.title, listOf(
                    MenuAction(b("Edit", "Редактировать"), "edit") { editBookmark(item) },
                    MenuAction(b("Open in new tab", "Открыть в новой вкладке"), "new") { newTab(item.url) },
                    MenuAction(b("Move to folder", "Переместить в папку"), "folder") { moveEntries(listOf(item), BOOKMARK_FOLDER) },
                    MenuAction(b("Move up", "Переместить выше"), "up") { reorder(item, -1) },
                    MenuAction(b("Move down", "Переместить ниже"), "down") { reorder(item, 1) },
                    MenuAction(b("Delete", "Удалить"), "trash", danger = true) { confirm(b("Delete bookmark?", "Удалить закладку?"), item.title) { remove(item); render() } }
                ))
            }) {
            if (!selecting) newTab(item.url)
            else {
                if (!selected.add(item.id)) selected.remove(item.id)
                val view = target.findViewWithTag<View>(item.id)
                view.isSelected = item.id in selected
                view.background = focusSurface(if (view.isSelected) colors.selected else android.graphics.Color.TRANSPARENT,
                    dp(12).toFloat(), colors.ink)
            }
        }
        card.tag = item.id
        card.isSelected = item.id in selected
        if (card.isSelected) card.background = focusSurface(colors.selected, dp(12).toFloat(), colors.ink)
        card.setOnLongClickListener {
            if (selecting) card.performClick()
            else {
                selecting = true
                selected.add(item.id)
                render()
            }
            true
        }
    }
}

internal fun MainActivity.historyList() {
    val parent = scroll()
    val scroll = parent.parent as android.widget.ScrollView
    val header = line()
    header.addView(icon("back", b("Back", "Назад")) { back() })
    header.addView(label(b("History", "История"), 28f, bold = true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    val headerSlot = android.widget.FrameLayout(this).apply {
        minimumHeight = dp(UI.touch)
        addView(header, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
    val layout = line(true)
    pane.removeView(scroll)
    pane.addView(layout, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    layout.addView(headerSlot, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        setMargins(dp(UI.gutter), dp(16), dp(UI.gutter), dp(8))
    })
    parent.setPadding(parent.paddingLeft, 0, parent.paddingRight, parent.paddingBottom)
    layout.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
    val list = line(true)
    val selection = linkedSetOf<Long>()
    val rows = linkedMapOf<Long, View>()
    val toolbar = line().apply {
        background = shape(colors.surface, dp(14).toFloat())
        visibility = View.GONE
    }
    toolbar.addView(icon("close", b("Cancel selection", "Отменить выбор"), opticalSize = 21) { cancelHistorySelection?.invoke() })
    val count = label("", 16f, bold = true)
    toolbar.addView(count, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    var cursor: Long? = null
    var group = ""
    var request = 0
    var selecting = false
    var more: View? = null
    var drag: Long? = null
    var edgeY = 0f
    var dragY = 0f
    val screenLocation = IntArray(2)
    fun paint(id: Long) {
        rows[id]?.apply {
            isSelected = id in selection
            val card = this as LinearLayout
            val controls = card.getChildAt(2) as android.widget.FrameLayout
            controls.getChildAt(0).visibility = if (selecting) View.GONE else View.VISIBLE
            if (selecting && controls.childCount == 1) {
                val marker = android.widget.FrameLayout(context)
                marker.addView(Symbol(context, "check", colors.onAccent, opticalSize = 16))
                controls.addView(marker,
                    android.widget.FrameLayout.LayoutParams(dp(22), dp(22), android.view.Gravity.CENTER))
            }
            if (controls.childCount > 1) controls.getChildAt(1).apply {
                visibility = if (selecting) View.VISIBLE else View.GONE
                if (selecting) {
                    background = if (card.isSelected) shape(colors.accent, dp(11).toFloat())
                        else shape(0, dp(11).toFloat(), colors.muted)
                    alpha = if (card.isSelected) 1f else .48f
                    (this as android.widget.FrameLayout).getChildAt(0).visibility = if (card.isSelected) View.VISIBLE else View.INVISIBLE
                }
            }
            background = focusSurface(if (isSelected) colors.selected else 0, dp(15).toFloat(), colors.ink)
        }
    }
    fun refreshSelection() {
        toolbar.visibility = if (selecting) View.VISIBLE else View.GONE
        header.visibility = if (selecting) View.GONE else View.VISIBLE
        count.text = b("${selection.size} selected", "Выбрано: ${selection.size}")
        rows.keys.forEach(::paint)
    }
    fun cancelSelection() {
        selecting = false
        cancelHistorySelection = null
        selection.clear()
        refreshSelection()
    }
    fun toggle(id: Long) {
        if (!selection.add(id)) selection.remove(id)
        paint(id)
        count.text = b("${selection.size} selected", "Выбрано: ${selection.size}")
    }
    fun extendDrag() {
        val anchor = drag ?: return
        val nearest = rows.entries.firstOrNull { (_, row) ->
            row.getLocationOnScreen(screenLocation)
            dragY >= screenLocation[1] && dragY < screenLocation[1] + row.height
        }?.key ?: return
        val keys = rows.keys.toList()
        val from = keys.indexOf(anchor)
        val to = keys.indexOf(nearest)
        if (from < 0 || to < 0) return
        for (index in minOf(from, to)..maxOf(from, to)) {
            val key = keys[index]
            if (selection.add(key)) paint(key)
        }
        count.text = b("${selection.size} selected", "Выбрано: ${selection.size}")
    }
    val edgeScroll = object : Runnable {
        override fun run() {
            if (drag == null || edgeY == 0f || !scroll.isAttachedToWindow) return
            scroll.scrollBy(0, edgeY.toInt())
            extendDrag()
            scroll.postOnAnimation(this)
        }
    }
    fun finishDrag() {
        drag = null
        edgeY = 0f
        scroll.removeCallbacks(edgeScroll)
        scroll.requestDisallowInterceptTouchEvent(false)
    }
    val pending = mutableListOf<Visit>()
    val undo = line().apply {
        setPadding(dp(12), dp(3), dp(6), dp(3))
        background = shape(colors.raised, dp(18).toFloat(), colors.line)
        elevation = dp(3).toFloat()
        visibility = View.GONE
    }
    val message = label("", 14f)
    undo.addView(message, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    pane.addView(undo, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, android.view.Gravity.BOTTOM).apply {
        setMargins(dp(14), 0, dp(14), dp(14))
    })
    val dismiss = Runnable {
        pending.clear()
        undo.visibility = View.GONE
    }
    val dates = mutableMapOf<Long, String>()
    val headings = mutableMapOf<String, View>()
    var generation = 0
    var append: (() -> Unit)? = null
    scroll.setOnScrollChangeListener { _, _, y, _, _ ->
        if (y + scroll.height + dp(260) >= parent.height) append?.invoke()
    }
    fun load(reset: Boolean, size: Int = 60, position: Int = 0) {
        if (reset) {
            append = null
            generation++
            undo.removeCallbacks(dismiss)
            dismiss.run()
            dates.clear()
            headings.clear()
            finishDrag()
            cursor = null
            group = ""
            rows.clear()
            list.removeAllViews()
        }
        val token = ++request
        val locale = if (b("en", "ru") == "ru") Locale.forLanguageTag("ru") else Locale.ENGLISH
        val query = searchText
        val before = cursor
        more?.isEnabled = false
        db({
            val dateFormat = DateFormat.getDateInstance(DateFormat.LONG, locale)
            val timeFormat = android.text.format.DateFormat.getTimeFormat(applicationContext)
            store.visits(query, before, size).map { visit ->
                val time = Date(visit.date)
                Triple(visit, dateFormat.format(time), displayAddress(visit.url) + " · " + timeFormat.format(time))
            }
        }) apply@ { entries ->
            if (token != request || !list.isAttachedToWindow) return@apply
            more?.let(list::removeView)
            more = null
            if (entries.isEmpty() && reset) empty(list,
                if (query.isBlank()) b("No browsing history", "История пока пуста") else b("No matching visits", "Нет подходящих посещений"),
                if (query.isBlank()) b("Visited pages appear here when history is enabled.", "Когда история включена, здесь появятся посещённые страницы.") else "",
                "history")
            var offset = 0
            fun addVisit(visit: Visit, date: String, subtitle: String) {
                if (date != group) {
                    group = date
                    headings[date] = addText(list, date, 14f, muted = true, bold = true).apply {
                        setPadding(dp(10), dp(14), dp(10), dp(6))
                    }
                }
                dates[visit.id] = date
                val title = pageLabel(visit.title, visit.url)
                val frame = VisitFrame(this)
                list.addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(2)
                    bottomMargin = dp(2)
                })
                val card = line().apply {
                    minimumHeight = dp(64)
                    setPadding(dp(12), dp(9), 0, dp(9))
                }
                frame.addView(card, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                card.addView(siteIconView(visit.url), LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) })
                val text = line(true)
                text.addView(label(title, 15f, bold = true).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                text.addView(label(subtitle, 13f, colors.muted).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                    setPadding(0, dp(4), 0, 0)
                })
                card.addView(text, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                val controls = android.widget.FrameLayout(this)
                card.addView(controls, LinearLayout.LayoutParams(dp(48), dp(48)))
                controls.addView(icon("more", b("Options", "Действия")) {
                    if (selecting) toggle(visit.id)
                    else contextActions(title, listOf(
                        MenuAction(b("Open in new tab", "Открыть в новой вкладке"), "new") { newTab(visit.url, private = false) },
                        MenuAction(b("Delete visit", "Удалить посещение"), "trash", danger = true) { db({ store.deleteVisits(setOf(visit.id)) }) { load(true) } }
                    ))
                })
                card.setOnClickListener {
                    if (selecting) toggle(visit.id)
                    else { privateMode = false; navigate(visit.url) }
                }
                rows[visit.id] = card
                paint(visit.id)
                card.setOnLongClickListener {
                    selecting = true
                    cancelHistorySelection = { finishDrag(); cancelSelection() }
                    drag = visit.id
                    selection.add(visit.id)
                    scroll.requestDisallowInterceptTouchEvent(true)
                    refreshSelection()
                    true
                }
                val batch = generation
                val swipe = HistorySwipe(this) {
                    if (batch == generation && list.isAttachedToWindow && !selecting && rows.remove(visit.id) != null) {
                        db({ store.deleteVisits(setOf(visit.id)) })
                        if (animate()) android.transition.TransitionManager.beginDelayedTransition(list,
                            android.transition.ChangeBounds().apply { duration = UI.control; interpolator = UI.ease })
                        list.removeView(frame)
                        dates.remove(visit.id)
                        if (date !in dates.values) {
                            headings.remove(date)?.let(list::removeView)
                            if (date == group) group = ""
                        }
                        if (rows.size < scroll.height / dp(64) + 4) append?.invoke()
                        if (rows.isEmpty() && more?.parent != list)
                            empty(list, b("No visits", "Нет посещений"), "", "history")
                        pending.add(visit)
                        message.text = b("Removed: ${pending.size}", "Удалено: ${pending.size}")
                        undo.visibility = View.VISIBLE
                        undo.removeCallbacks(dismiss)
                        undo.postDelayed(dismiss, 4500)
                    } else {
                        frame.reveal(0f)
                        card.translationX = 0f
                        card.isEnabled = true
                    }
                }
                card.setOnTouchListener { view, event ->
                    if (swipe.touch(card, event, !selecting && drag == null)) return@setOnTouchListener true
                    if (drag == null) return@setOnTouchListener false
                    when (event.actionMasked) {
                        android.view.MotionEvent.ACTION_MOVE -> {
                            dragY = event.rawY
                            extendDrag()
                            scroll.getLocationOnScreen(screenLocation)
                            val top = screenLocation[1]
                            val bottom = top + scroll.height
                            val next = when {
                                dragY < top + dp(50) -> -dp(7).toFloat()
                                dragY > bottom - dp(50) -> dp(7).toFloat()
                                else -> 0f
                            }
                            if (next != edgeY) {
                                edgeY = next
                                scroll.removeCallbacks(edgeScroll)
                                if (edgeY != 0f) scroll.postOnAnimation(edgeScroll)
                            }
                            true
                        }
                        android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                            view.isPressed = false
                            finishDrag()
                            true
                        }
                        else -> false
                    }
                }
            }
            fun renderBatch(restore: Int = 0) {
                val limit = minOf(entries.size, offset + maxOf(10, (scroll.height + restore) / dp(64) + 4))
                while (offset < limit) {
                    val (visit, date, subtitle) = entries[offset++]
                    addVisit(visit, date, subtitle)
                }
                append = if (offset < entries.size) ({ renderBatch() }) else null
                if (append == null && entries.size == size) {
                    cursor = entries.last().first.id
                    more = button(b("Load more", "Показать ещё")) { load(false) }.also { list.addView(it) }
                }
            }
            renderBatch(position)
            if (position > 0) list.post { scroll.scrollTo(0, position) }
        }
    }
    undo.addView(button(b("Undo", "Отменить")) {
        val visits = pending.toList()
        val position = scroll.scrollY
        undo.removeCallbacks(dismiss)
        dismiss.run()
        if (visits.isNotEmpty()) {
            db({ store.undoVisits(visits) })
            cancelSelection()
            load(true, maxOf(60, rows.size + visits.size), position)
        }
    })
    toolbar.addView(icon("selectVisits", b("Select all visits", "Выбрать все посещения")) {
        val query = searchText
        db({ store.visitIds(query) }) { ids ->
            if (selecting && query == searchText && list.isAttachedToWindow) {
                selection.addAll(ids)
                refreshSelection()
            }
        }
    })
    toolbar.addView(icon("trash", b("Delete selected visits", "Удалить выбранные посещения")) {
        if (selection.isNotEmpty()) confirm(b("Delete selected visits?", "Удалить выбранные посещения?"), count.text.toString()) {
            val ids = selection.toSet()
            db({ store.deleteVisits(ids) }) { cancelSelection(); load(true) }
        }
    })
    header.addView(icon("more", b("History actions", "Действия с историей")) {
        contextActions(b("History", "История"), listOf(
            MenuAction(b("Select visits", "Выбрать посещения"), "check") {
                if (selecting) cancelSelection() else {
                    selecting = true
                    cancelHistorySelection = { finishDrag(); cancelSelection() }
                    refreshSelection()
                }
            },
            MenuAction(b("Clear history", "Очистить историю"), "trash", danger = true) {
                confirm(b("Clear all browsing history?", "Очистить всю историю посещений?"), "") {
                    db({ store.clearHistory() }) { cancelSelection(); load(true) }
                }
            }
        ))
    })
    filter(parent, b("Search history", "Поиск по истории")) { searchText = it; cancelSelection(); load(true) }
    headerSlot.addView(toolbar, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    parent.addView(list)
    list.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) { append = null; undo.removeCallbacks(dismiss); dismiss.run(); finishDrag() }
    })
    list.post { load(true) }
}
