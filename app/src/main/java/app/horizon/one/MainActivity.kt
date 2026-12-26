package app.horizon.one

import android.app.Activity
import android.app.Dialog
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.doOnLayout
import androidx.core.view.doOnNextLayout
import androidx.core.view.doOnPreDraw
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.concurrent.Executors


internal class MainActivity : Activity() {
    companion object {
        private var sharedStore: Store? = null
        private val database = Executors.newSingleThreadExecutor()
        private val fileWork = Executors.newFixedThreadPool(2)
    }

    internal lateinit var browser: Browser
    internal lateinit var store: Store
    internal val catalog = mutableMapOf<String, MutableList<Entry>>()
    internal val prefs = mutableMapOf<String, String>()
    internal val privates = mutableListOf<Entry>()
    internal var privateMode = false
    internal var active: String? = null
    internal var screen = "home"
    internal var currentFolder = ""
    internal var searchText = ""
    internal var selecting = false
    internal val selected = mutableSetOf<String>()
    internal val collapsed = mutableSetOf<String>()
    internal var ready = false
    internal lateinit var root: FrameLayout
    internal lateinit var rail: LinearLayout
    internal lateinit var pane: FrameLayout
    internal lateinit var chrome: LinearLayout
    internal lateinit var colors: Palette
    private var progress: LoadLine? = null
    private var errorView: View? = null
    private var controlsSnapshot = -1L
    private var addressOverlay: View? = null
    private val navigationTrail = ArrayDeque<String>()
    private val primaryScreens = listOf("home", "tabs", "saved")
    private var motionDirection = 1
    private var stage: FrameLayout? = null
    private var primaryDock: Dock? = null
    private var dockPrivate = false
    private var dockKeys = emptyList<String>()
    private var menuAnchor: View? = null
    internal val settingValues = mutableMapOf<String, TextView>()
    private var engineIndicator: FrameLayout? = null
    private var pendingLink: String? = null
    private var picked: ((Intent?) -> Unit)? = null
    private var permissions: ((Boolean) -> Unit)? = null
    internal var sheet: Dialog? = null
    private var immersive = false
    private val pip by lazy { PictureInPicture(this) }
    internal val age by lazy { TabAge(this) }
    internal val saving = mutableSetOf<String>()
    internal var reader: android.webkit.WebView? = null
    internal var offlineItem: Entry? = null

    override fun onPictureInPictureModeChanged(active: Boolean, config: Configuration) {
        super.onPictureInPictureModeChanged(active,config)
        pip.pipChanged(active)
    }

    internal val downloads by lazy { Downloads(this) }
    private val favicons by lazy { Favicons(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        welcomeStep = savedInstanceState?.getInt("welcomeStep") ?: 0
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.isNavigationBarContrastEnforced = false
        store = sharedStore ?: Store(applicationContext).also { sharedStore = it }
        Filters.start(applicationContext)
        browser = Browser(this)
        IncognitoNotification.dismiss(this)
        pendingLink = intentUrl(intent)
        setIntent(Intent())
        val shell = FrameLayout(this)
        shell.setBackgroundColor(Palette.forTheme(systemDark()).bg)
        setContentView(shell)
        shell.post { if (!isDestroyed) runCatching { browser.cleanAbandonedProfiles() } }
        reload {
            ready = true
            rootCheck()
            val savedFolders = savedInstanceState?.getStringArrayList("collapsedFolders")
            if (savedFolders != null) {
                collapsed.addAll(savedFolders)
            } else if (list(TAB).size > 20) {
                // Build off-screen groups on demand in large sessions.
                val activeFolder = tab(setting("active", ""))?.folder
                list(TAB_FOLDER).filterNot { it.id == activeFolder }.mapTo(collapsed, Entry::id)
            }
            if (savedInstanceState?.getString("screen") == "welcome" ||
                setting("welcome", "false") == "false") screen = "welcome"
            else {
                val link = pendingLink
                pendingLink = null
                if (link != null && newTab(link, private = false)) return@reload
                val restored = setting("active", "")
                val route = savedInstanceState?.getString("screen")
                if (route in setOf("home", "tabs", "saved", "settings", "personalization", "navigation", "about", "downloads", "history")) {
                    screen = requireNotNull(route)
                    active = restored.takeIf { tab(it) != null }
                    currentFolder = savedInstanceState?.getString("folder").orEmpty()
                    navigationTrail.addAll(savedInstanceState?.getStringArrayList("trail").orEmpty())
                    render()
                    val position = savedInstanceState?.getInt("scroll") ?: 0
                    screenScroll?.doOnLayout { screenScroll?.scrollTo(0, position) }
                    return@reload
                }
                if (setting("restore", "true") == "true" && tab(restored)?.url?.isNotEmpty() == true) {
                    openTab(restored)
                    return@reload
                }
            }
            render()
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { back() }
        disk {
            cacheDir.resolve("private-transfers").listFiles()?.forEach {
                if (!Transfers.active.containsKey(it.name.substringBefore('.'))) it.delete()
            }
            cacheDir.resolve("uploads").deleteRecursively()
            cacheDir.resolve("site-icons").deleteRecursively()
        }
        downloads.removeInterrupted()
    }

    private fun rootCheck() {
        window.decorView.post {
            if (!isDestroyed && ready && screen!="welcome" && !immersive) age.check()
        }
    }

    internal fun reload(after: () -> Unit) {
        db({
            val entries = (portableKinds +  DOWNLOAD).associateWith { store.entries(it).toMutableList() }
            entries to store.settings()
        }) { (rows, settings) ->
            catalog.clear()
            catalog.putAll(rows)
            prefs.clear()
            prefs.putAll(settings)
            browser.configure()
            after()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("welcomeStep", welcomeStep)
        if (!privateMode && !immersive) {
            outState.putString("screen", screen)
            outState.putStringArrayList("trail", ArrayList(navigationTrail))
            outState.putString("folder", currentFolder)
            outState.putStringArrayList("collapsedFolders", ArrayList(collapsed))
            outState.putInt("scroll", screenScroll?.scrollY ?: 0)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val url = intentUrl(intent) ?: return
        if (!ready || screen == "welcome") pendingLink = url else newTab(url)
    }

    private fun intentUrl(intent: Intent?): String? =
        intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString?.let(Address::web)

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!ready) return
        if (immersive) {
            browser.visible?.custom?.requestLayout()
            root.requestApplyInsets()
            return
        }
        if (screen == "web" && browser.visible?.session?.hasFocus() == true &&
            colors == interfacePalette(dark(),modern) && addressOverlay == null && browser.visible?.crashed == false) {
            controlsSnapshot = -1L
            updateWeb()
            root.requestApplyInsets()
            return
        }
        render(configurationChanged = true)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= 10) previews.clear()
        if (level >= 10) browser.trim(if (level >= 40) 1 else 2)
    }

    override fun onStart() {
        super.onStart()
        browser.setForeground(true)
        if (ready && !immersive && !selecting && sheet == null && screen!="welcome") age.check()
    }

    override fun onStop() {
        age.save()
        disk { Protection.flush(applicationContext) }
        if (!isInPictureInPictureMode) browser.setForeground(false)
        else browser.visible?.let { page ->
            if (!page.crashed) page.session.evaluateJavascript("document.querySelectorAll('video').forEach(v=>v.pause())",null)
            browser.exitFullScreen(page)
        }
        browser.flushCookies()
        super.onStop()
    }

    override fun onDestroy() {
        pageMotion.cancel()
        primaryDock?.motion?.cancel()
        controlMotion?.cancel()
        if (privates.isNotEmpty()) clearPrivateUploads()
        if (::browser.isInitialized) { browser.dispose() }
        IncognitoNotification.dismiss(this)
        clearNotice.run()
        sheet?.dismiss()
        releaseReader()
        super.onDestroy()
    }

    @Deprecated("Required for Android 10–12")
    override fun onBackPressed() = back()

    internal var cancelHistorySelection: (() -> Unit)? = null

    internal fun back() {
        if (!ready) {
            finish()
            return
        }
        if (immersive) {
            browser.visible?.let(browser::exitFullScreen)
            return
        }
        if (addressOverlay != null) {
            closeAddress()
            return
        }
        
        if (screen == "history" && cancelHistorySelection != null) {
            cancelHistorySelection?.invoke()
            return
        }
        if (selecting && screen in setOf("tabs","saved","downloads","offline")) {
            selecting = false
            selected.clear()
            if (screen == "tabs") updateTabSelection?.invoke() else render()
            return
        }
        if (screen == "web" && browser.visible?.back == true) browser.visible?.session?.goBack()
        else if (screen == "welcome" && welcomeStep > 0) {
            motionDirection = -1
            welcomeStep--
            render(true)
        }
        else if (screen == "welcome") finishWelcome()
        else if (navigationTrail.isNotEmpty()) {
            val previous = navigationTrail.removeLast()
            if (previous == "web" && active?.let(::tab)?.url?.isNotEmpty() == true) openTab(active!!, returning = true)
            else go(if (previous == "web") "home" else previous, remember = false)
        }
        else if ((screen == "tabs" || screen == "saved") && currentFolder.isNotEmpty()) {
            currentFolder = ""
            motionDirection = -1
            render(true)
        }
        else if (screen == "home") finish()
        else if (screen == "web" && privateMode) go("tabs", remember = false)
        else if (screen != "web" && active?.let(::tab)?.url?.isNotEmpty() == true &&
            (screen != "tabs" || privates.any { it.id == active } == privateMode)) openTab(active!!, returning = true)
        else go("home", remember = false)
    }

    internal fun <T> db(block: () -> T, done: (T) -> Unit = {}) {
        database.execute {
            runCatching(block).fold(
                { value ->
                    runOnUiThread { if (!isDestroyed) done(value) }
                    if (::store.isInitialized && store.iconsDirty) database.execute {
                        runCatching { store.sweepIcons(favicons) }
                    }
                },
                { runOnUiThread { if (!isDestroyed) notice(b("Unable to save or read data", "Не удалось сохранить или прочитать данные")) } }
            )
        }
    }

    internal fun disk(action: () -> Unit) {
        fileWork.execute(action)
    }


    internal fun list(kind: String) = catalog.getOrPut(kind) { mutableListOf() }
    internal fun tab(id: String) = privates.firstOrNull { it.id == id } ?: list(TAB).firstOrNull { it.id == id }
    internal fun setting(key: String, fallback: String) = prefs[key] ?: fallback

    internal fun change(key: String, value: String) {
        prefs[key] = value
        db({ store.set(key, value) })
    }

    internal fun b(english: String, russian: String): String =
        if (setting("language", "system").let { if (it == "system") resources.configuration.locales[0].language else it } == "ru") russian else english

    private fun systemDark() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    internal fun dark() = setting("theme", "system").let { it == "dark" || (it == "system" && systemDark()) }
    internal fun dp(value: Int) = (resources.displayMetrics.density * value).toInt()
    internal fun animate() = setting("animations", "true") == "true" && android.animation.ValueAnimator.areAnimatorsEnabled()

    internal fun put(entry: Entry, private: Boolean = false) {
        val wasPrivate = privates.any { it.id == entry.id }
        if (private || wasPrivate) {
            check(entry.kind == TAB)
            if (wasPrivate) privates[privates.indexOfFirst { it.id == entry.id }] = entry
            else {
                privates.add(entry)
                updateIncognitoNotification()
            }
            return
        }
        val target = list(entry.kind)
        val index = target.indexOfFirst { it.id == entry.id }
        if (index >= 0) target[index] = entry else target.add(entry)
        db({ store.put(entry) })
    }

    private var notificationAsked = false

    private fun updateIncognitoNotification() {
        if (privates.isEmpty()) {
            IncognitoNotification.dismiss(this)
            return
        }
        IncognitoNotification.show(this)
        if (Build.VERSION.SDK_INT >= 33 && !notificationAsked &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notificationAsked = true
            window.decorView.post {
                if (!isDestroyed && privates.isNotEmpty())
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 905)
            }
        }
    }

    internal fun endIncognito() {
        val ids = privates.map(Entry::id).toSet()
        if (ids.isEmpty()) return
        val wasPrivate = privateMode || active in ids
        sheet?.takeIf { wasPrivate }?.dismiss()
        closeTabs(ids)
        if (wasPrivate) { privateMode = false; defaultHome() }
    }

    internal fun remove(entry: Entry) {
        list(entry.kind).removeAll { it.id == entry.id }
        db({ store.remove(entry.id) })
    }

    private val tabCreation = TabCreationPolicy()

    internal fun tabLimit() = TabCreationPolicy.limit(prefs["tabLimit"])

    private fun reserveTab(private: Boolean): Boolean {
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
        val limit = tabLimit()
        if (!tabCreation.hasRoom(list(TAB).size, privates.size, limit)) {
            notice(b("Tab limit reached ($limit). Close a tab to continue.",
                "Достигнут лимит вкладок ($limit). Закройте вкладку, чтобы продолжить."),
                b("Tabs", "Вкладки")) { go("tabs") }
            return false
        }
        return !private || allowPrivate()
    }

    private fun createTab(private: Boolean, folder: String = "", url: String = ""): Entry {
        val group = if (private) "" else folder
        val siblings = (if (private) privates else list(TAB)).filter { it.folder == group }
        val first = siblings.minOfOrNull(Entry::order) ?: 0L
        if (first == Long.MIN_VALUE) {
            siblings.sortedBy(Entry::order).forEachIndexed { i, entry ->
                put(entry.copy(order = i.toLong()), private)
            }
        }
        val position = if (first == Long.MIN_VALUE) -1L else first - 1L
        return Entry(TAB, folder = group, url = url, order = position).also { put(it, private); if (!private) age.touch(it.id) }
    }

    internal fun newTab(url: String = "", folder: String = "", private: Boolean = privateMode, background: Boolean = false): Boolean {
        if (url.isEmpty() && !tabCreation.acceptBlankRequest(android.os.SystemClock.uptimeMillis())) return false
        if (!reserveTab(private)) return false
        val item = createTab(private, folder, url)
        if (!background) openTab(item.id)
        else if (screen != "web") render()
        else updateWeb()
        return true
    }

    internal fun allowPrivate(): Boolean {
        if (browser.privateAvailable()) return true
        notice(b("Private tabs require an updated Android System WebView", "Для приватных вкладок обновите Android System WebView"))
        return false
    }

    internal fun popup(private: Boolean): Entry? =
        if (reserveTab(private)) createTab(private) else null

    internal fun discardPopup(item: Entry, private: Boolean) {
        if (private) closeTabs(setOf(item.id)) else remove(item)
    }

    internal fun openTab(id: String, returning: Boolean = false) {
        val item = tab(id) ?: return
        active = id
        privateMode = privates.any { it.id == id }
        if (!privateMode) { age.touch(id); change("active", id) }
        go(if (item.url.isEmpty() && browser.get(id) == null) "home" else "web", remember = !returning)
    }

    internal fun closeTab(id: String) {
        closeTabs(setOf(id))
    }

    internal fun closeTabs(ids: Set<String>) {
        val normal = list(TAB).filter { it.id in ids }
        list(TAB).removeAll { it.id in ids }
        val hadPrivate = privates.isNotEmpty()
        privates.removeAll { it.id in ids }
        ids.forEach { browser.close(it); previews.remove(it) }
        if (hadPrivate && privates.isEmpty()) {
            browser.endPrivateSession()
            clearPrivateUploads()
            updateIncognitoNotification()
        }
        if (normal.isNotEmpty()) {
            age.remove(normal.map { it.id })
            db({ store.closeTabs(normal) })
        }
        if (active in ids) {
            if (normal.any { it.id == active }) change("active", "")
            active = null
            if (screen == "web") screen = if (privateMode) "tabs" else "home"
        }
        if (screen == "tabs" && !selecting && refreshTabs != null) refreshTabs?.invoke()
        else render()
    }

    internal fun go(target: String, remember: Boolean = true, folder: String = "") {
        val transition = target != screen
        closeAddress()
        if (target in primaryScreens || target == "web") navigationTrail.clear()
        else if (transition && remember && screen != "welcome") navigationTrail.addLast(screen)
        if (transition) {
            motionDirection = if (screen in primaryScreens && target in primaryScreens) {
                (primaryScreens.indexOf(target) - primaryScreens.indexOf(screen)).compareTo(0)
            } else if (remember) 1 else -1
            if (screen == "web" && target == "tabs" && setting("tabLayout", "grid") != "list") browser.visible?.let { page ->
                if (animate() && !page.crashed && page.failure == 0 && (page.private || page.progress == 100)) previews.capture(page, pane)
            }
            selected.clear()
            selecting = false
            searchText = ""
            currentFolder = folder
            if (screen == "web" && target != "web") browser.hide()
        }
        screen = target
        render(transition)
    }

    internal fun location(page: Page, url: String) {
        if (browser.get(page.id) !== page) return
        val current = tab(page.id) ?: return
        if (current.url != url) put(current.copy(url = url, title = ""), page.private)
    }

    internal fun title(page: Page, title: String) {
        if (browser.get(page.id) !== page) return
        val current = tab(page.id) ?: return
        val safeTitle = pageLabel(title, current.url).take(4096)
        if (current.title != safeTitle) put(current.copy(title = safeTitle), page.private)
    }

    internal fun record(page: Page) {
        if (page.private) return
        val current = list(TAB).firstOrNull { it.id == page.id } ?: return
        if (current.url.isEmpty() || page.lastRecorded == current.url) return
        page.lastRecorded = current.url
        db({ store.record(current.url, current.title) })
    }

    internal fun siteIcon(url: String, icon: android.graphics.Bitmap) = favicons.remember(url, icon)

    internal fun pageChanged(page: Page) {
        if (page == browser.visible && screen == "web") updateWeb()
    }

    private fun ensurePrivacy() {
        if (privateMode || screen == "web" && browser.visible?.private == true) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    internal fun render(transition: Boolean = false, configurationChanged: Boolean = false) {
        if (!ready || isDestroyed || immersive) return
        closeAddress()
        menuAnchor = null
        updateTabSelection = null
        refreshTabs = null
        cancelHistorySelection = null
        settingValues.clear()
        updateSuggestionSetting = null
        engineIndicator = null
        controlMotion?.cancel()
        controlMotion = null
        pageMotion.cancel()
        errorView = null
        progress = null
        releaseReader()
        if (renderedScreen=="downloads") downloads.clearRows()
        val previous = renderedScreen
        val enteringGrid = previous == "web" && screen == "tabs"
        val opening = previous == "tabs" && screen == "web"
        val motionId = active?.takeIf { transition && (enteringGrid || opening) && animate() && ::pane.isInitialized }
        val image = if (privateMode) previews.takeTransient(motionId) else motionId?.let { previews[it] }
        val source = when {
            motionId == null -> null
            opening && browser.get(motionId) == null -> null
            opening -> pane.findPreview(motionId)?.takeIf { it.isShown && it.getLocalVisibleRect(android.graphics.Rect()) }?.let(::boundsOf)
            image != null -> boundsOf(pane)
            else -> null
        }
        val scrollOffset = screenScroll?.scrollY?.takeIf { previous == screen } ?: 0
        val oldPane = if (::pane.isInitialized) pane else null
        val nextColors = interfacePalette(dark(),modern)
        val primary = screen in primaryScreens
        val sharedStage = stage?.takeIf { primary && previous in primaryScreens && colors == nextColors && !configurationChanged }
        val reuseSettings = screen == "settings" && previous == screen && oldPane != null
        screenScroll = null
        renderedScreen = screen
        colors = nextColors
        ensurePrivacy()
        val outgoing = if (sharedStage != null && transition && animate() && dockPrivate == privateMode) oldPane else null

        if (sharedStage != null) {
            for (index in sharedStage.childCount - 1 downTo 0) {
                val child = sharedStage.getChildAt(index)
                child.animate().cancel()
                if (child != outgoing) sharedStage.removeViewAt(index)
            }
            pane = FrameLayout(this).apply { setBackgroundColor(colors.bg) }
            sharedStage.addView(pane, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        } else if (reuseSettings) {
            pane.removeAllViews()
            root.setBackgroundColor(colors.bg)
        } else {
            (browser.visible?.let { browser.view().parent } as? FrameLayout)?.removeView(browser.view())
            clearNotice.run()
            root = FrameLayout(this).apply { setBackgroundColor(colors.bg) }
            rail = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            pane = FrameLayout(this).apply { if (primary) setBackgroundColor(colors.bg) }
            stage = if (primary) FrameLayout(this).apply {
                addView(pane, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            } else null
            chrome = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            primaryDock = null
            root.addView(rail, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            rail.addView(stage ?: pane, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            if (primary) root.addView(chrome, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
            else rail.addView(chrome, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
                val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                root.setPadding(safe.left, if (immersive) 0 else safe.top, safe.right, maxOf(if (immersive) 0 else safe.bottom, keyboard))
                if (screen == "web" && android.os.Build.VERSION.SDK_INT >= 30 && keyboard > 0) {
                    // Root padding has already reduced the space allocated to Chromium.
                    WindowInsetsCompat.Builder(insets)
                        .setInsets(WindowInsetsCompat.Type.ime(), androidx.core.graphics.Insets.NONE)
                        .build()
                } else insets
            }
            setContentView(root)
        }
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = !dark()
            isAppearanceLightNavigationBars = !dark()
        }
        if (screen != "web") {
            browser.hide()
        }
        when (screen) {
            "welcome" -> welcome()
            "home" -> home()
            "web" -> web()
            "tabs" -> tabList()
            "saved" -> bookmarkList()
            "history" -> historyList()
            "offline" -> offlinePages()
            "reader" -> offlineItem?.let { readOffline(it) } ?: offlinePages()
            "protection" -> dashboard()
            "downloads" -> downloads.render()
            "personalization" -> personalization()
            "navigation" -> navigationEditor()
            "settings" -> settings()
            "about" -> about()
        }
        if (primary) updatePrimaryDock()
        root.requestApplyInsets()
        if (scrollOffset > 0) screenScroll?.scrollTo(0, scrollOffset)
        if (scrollOffset > 0) screenScroll?.let { view -> view.doOnLayout { view.scrollTo(0, scrollOffset) } }
        if (source != null && motionId != null && (opening || image != null && pane.findPreview(motionId) != null)) {
            val container = pane
            root.doOnPreDraw {
                if (pane !== container || active != motionId || isDestroyed) return@doOnPreDraw
                val dest = if (opening) pane else pane.findPreview(motionId) ?: return@doOnPreDraw
                if (enteringGrid) {
                    val area = boundsOf(dest)
                    val bottom = root.height - dp(UI.navigation + 40)
                    if (area.bottom > bottom) screenScroll?.scrollBy(0, area.bottom - bottom)
                }
                if (opening) {
                    if (browser.visible?.failure == 0 && !immersive) pageMotion.expand(container, source, boundsOf(container))
                } else if (image != null) pageMotion.shrink(this, image, source, boundsOf(dest))
            }
        } else if (privateMode && transition && (enteringGrid || opening) && animate()) {
            pane.alpha = .7f
            pane.animate().alpha(1f).setDuration(UI.screen).setInterpolator(UI.ease).start()
        } else if (transition && animate() && !reuseSettings) {
            val direction = motionDirection * if (root.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1
            pane.translationX = dp(if (outgoing == null) 22 else 31).toFloat() * direction
            pane.animate().translationX(0f).setDuration(UI.screen).setInterpolator(UI.ease).start()
            if (outgoing != null) {
                outgoing.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                outgoing.animate().translationX(-dp(25).toFloat() * direction)
                    .setDuration(UI.screen).setInterpolator(UI.ease)
                    .withEndAction { sharedStage?.removeView(outgoing) }.start()
            }
        }
    }

    internal fun line(vertical: Boolean = false) = LinearLayout(this).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = if (vertical) Gravity.TOP else Gravity.CENTER_VERTICAL
    }

    internal fun label(value: String, size: Float = 16f, ink: Int = colors.ink, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(ink)
            typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
            if (modern && bold) {
                typeface = Typeface.create(Typeface.DEFAULT, if (size >= 23f) 700 else 590, false)
                letterSpacing = if (size >= 23f) -.032f else -.012f
            }
            includeFontPadding = false
        }

    internal fun button(value: String, primary: Boolean = false, run: () -> Unit) =
        label(value, 15f, if (primary) colors.bg else colors.ink, true).apply {
            minHeight = dp(48)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = interactive(if (primary) colors.ink else colors.surface, dp(14).toFloat(), colors.ink)
            setOnClickListener { run() }
        }

    internal fun icon(name: String, description: String, active: Boolean = false, enabled: Boolean = true, count: String = "", opticalSize: Int = 24, run: () -> Unit) =
        Symbol(this, name, if (active) colors.accent else colors.ink, count, opticalSize).apply {
            contentDescription = description
            minimumHeight = dp(48)
            minimumWidth = dp(48)
            background = interactive(if (active) colors.selected else Color.TRANSPARENT, dp(12).toFloat(), colors.ink)
            isEnabled = enabled
            alpha = if (enabled) 1f else .4f
            setOnClickListener { if (enabled) { menuAnchor = it; run() } }
            if (enabled) {
                setOnTouchListener { view, event ->
                    if (!this@MainActivity.animate()) return@setOnTouchListener false
                    val scale = if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) .96f else 1f
                    if (event.actionMasked in setOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL)) {
                        view.animate().scaleX(scale).scaleY(scale).setDuration(105)
                            .setInterpolator(UI.ease).start()
                    }
                    false
                }
            }
        }

    internal fun spacer(parent: LinearLayout, height: Int) = parent.addView(View(this), LinearLayout.LayoutParams(1, dp(height)))

    internal fun addText(parent: LinearLayout, text: String, size: Float = 16f, muted: Boolean = false, bold: Boolean = false): TextView =
        label(text, size, if (muted) colors.muted else colors.ink, bold).also { parent.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }

    internal fun field(hint: String, value: String = "", secret: Boolean = false) = EditText(this).apply {
        setTextColor(colors.ink)
        setHintTextColor(colors.muted)
        textSize = 16f
        setSingleLine()
        inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_GO
        this.hint = hint
        setText(value)
        minHeight = dp(50)
        setPadding(dp(14), dp(11), dp(14), dp(11))
        background = material(colors.raised, dp(13).toFloat(), colors.line)
    }

    internal fun scroll(): LinearLayout {
        val container = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        screenScroll = container
        val bottom = if (screen in primaryScreens) 20 + UI.navigation + 16 else 20
        val body = line(true).apply { setPadding(dp(UI.gutter), dp(16), dp(UI.gutter), dp(bottom)) }
        container.addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        pane.addView(container, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        return body
    }

    internal fun heading(body: LinearLayout, title: String, subtitle: String = "") {
        if (screen !in primaryScreens && screen != "welcome" && screen != "web") {
            val header = line()
            header.addView(icon("back", b("Back", "Назад")) { back() })
            header.addView(label(title, 26f, bold = true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            body.addView(header)
        } else addText(body, title, 26f, bold = true)
        if (subtitle.isNotEmpty()) {
            spacer(body, 6)
            addText(body, subtitle, 14f, muted = true)
        }
        spacer(body, 18)
    }

    internal fun row(parent: LinearLayout, title: String, subtitle: String = "", symbol: String? = null, menu: (() -> Unit)? = null, favicon: String = "", action: () -> Unit): LinearLayout {
        val card = line().apply {
            minimumHeight = dp(52)
            setPadding(dp(10), dp(4), if (menu == null) dp(10) else 0, dp(4))
            background = interactive(android.graphics.Color.TRANSPARENT, dp(12).toFloat(), colors.ink)
        }
        val iconSize = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(8) }
        if (favicon.isNotBlank()) card.addView(siteIconView(favicon), iconSize)
        else if (symbol != null) card.addView(Symbol(this, symbol, colors.accent), iconSize)
        val titleBox = line(true).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(46) }
        val name = addText(titleBox, title, 15f, bold = true)
        name.maxLines = 2
        name.ellipsize = TextUtils.TruncateAt.END
        if (subtitle.isNotEmpty()) {
            spacer(titleBox, 4)
            addText(titleBox, subtitle, 13f, muted = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        }
        card.setOnClickListener { anchorMenu(it); action() }
        card.addView(titleBox, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (menu != null) card.addView(icon("more", b("Options", "Действия"), run = menu), LinearLayout.LayoutParams(dp(48), dp(48)))
        parent.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        parent.addView(View(this).apply { setBackgroundColor(colors.line); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
            LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { marginStart = dp(10); marginEnd = dp(10) })
        return card
    }

    internal fun empty(parent: LinearLayout, title: String, detail: String = "", glyph: String = "site") {
        val box = line(true).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(24), dp(16), dp(16))
        }
        box.addView(Symbol(this, glyph, colors.accent).apply { background = material(colors.surface, dp(14).toFloat()) }, LinearLayout.LayoutParams(dp(44), dp(44)))
        spacer(box, 8)
        addText(box, title, 16f, bold = true).gravity = Gravity.CENTER
        if (detail.isNotEmpty()) {
            spacer(box, 6)
            addText(box, detail, 14f, muted = true).gravity = Gravity.CENTER
        }
        parent.addView(box, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    internal fun pageLabel(title: String, url: String): String {
        val text = title.trim()
        return if (text.isBlank() || text.startsWith("https://", true) || text.startsWith("http://", true))
            displayAddress(url) else text
    }

    internal fun folderMark(): View = Symbol(this, "folder", Color.WHITE, opticalSize = 22).apply {
        background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xff849ceb.toInt(), 0xff5368ba.toInt())
        ).apply { cornerRadius = dp(11).toFloat() }
    }

    internal fun siteIconView(url: String, size: Int = 36): View {
        val domain = android.net.Uri.parse(url).host?.lowercase()?.removePrefix("www.")
        val brand = when (domain) {
            "bing.com" -> "Bing"
            "google.com" -> "Google"
            "duckduckgo.com" -> "DuckDuckGo"
            "search.brave.com" -> "Brave Search"
            "yandex.ru" -> "Яндекс"
            "startpage.com" -> "Startpage"
            "search.yahoo.com" -> "Yahoo"
            else -> null
        }
        if (brand != null) {
            if (size >= 48) return engineBadge(brand, size - 22).apply {
                background = material(colors.surface, dp(15).toFloat())
            }
            return engineBadge(brand, minOf(size, 20))
        }
        val tile = FrameLayout(this).apply {
            background = material(colors.surface, dp(if (size >= 48) 15 else 11).toFloat())
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        tile.addView(Symbol(this, "site", colors.accent), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (url.isNotBlank()) {
            val image = android.widget.ImageView(this).apply {
                val inset = dp(when { size >= 48 -> 11; size < 20 -> 2; else -> 6 })
                setPadding(inset, inset, inset, inset)
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            }
            tile.addView(image, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            favicons.bind(image, url) { tile.getChildAt(0).visibility = View.INVISIBLE }
        }
        return tile
    }

    internal fun <T> grid(body: LinearLayout, entries: List<T>, columns: Int, gap: Int = 8, cell: (T) -> View) {
        entries.chunked(columns).forEach { chunk ->
            val strip = line().apply {
                gravity = Gravity.TOP
                isBaselineAligned = false
            }
            repeat(columns) { index ->
                val lp = LinearLayout.LayoutParams(0, if (index < chunk.size) WRAP_CONTENT else 0, 1f).apply { if (index > 0) marginStart = dp(gap) }
                strip.addView(if (index < chunk.size) cell(chunk[index]) else View(this), lp)
            }
            body.addView(strip, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(gap) })
        }
    }

    private fun glassPanel(
        content: View, radius: Int, source: View? = null, dock: Boolean = false
    ): FrameLayout {
        val capture = if (privateMode || window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) null else source
        val sheetSurface = source === root
        val sample = if (capture != null && sheetSurface && screen == "web") pane else capture
        val corner = if (modern && sheetSurface) radius + 4 else radius
        val backdrop = GlassBackdrop(this, sample, colors, dark(), corner, sheetSurface, dock, modern)
        return object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                backdrop.measure(
                    MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
                )
            }
        }.apply {
            addView(backdrop, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(content, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(corner).toFloat())
                }
            }
            clipToOutline = sheetSurface
            elevation = resources.displayMetrics.density * if (dock) 3f else 4f
            outlineAmbientShadowColor = if (dark()) 0x78000000 else 0x280f192c
            outlineSpotShadowColor = if (dark()) 0x98000000.toInt() else 0x350f192c
        }
    }

    private data class DockAction(val icon: String, val name: String, val enabled: Boolean = true, val run: () -> Unit)
    private data class Dock(
        val frame: View, val bar: LinearLayout, val marker: View?, val backdrops: List<GlassBackdrop>,
        var motion: android.animation.ValueAnimator? = null, var position: Float? = null, var selection: Int = -1
    )

    private fun dock(actions: List<DockAction>, source: View?, hasSelection: Boolean): Dock {
        val web = screen == "web"
        val size = if (web) 48 else UI.navigation
        val edge = if (web) 8 else 16
        val container = line(true).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(edge), dp(if (web) 6 else 4), dp(edge), dp(if (web) 2 else 10))
            clipChildren = false
            clipToPadding = false
        }
        val cluster = FrameLayout(this)
        val indicator = if (hasSelection) View(this).apply {
            background = if (modern) material(colors.selected, dp(size / 2).toFloat(), layer = Layer.LENS)
            else GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                if (dark()) intArrayOf(0x28ffffff, 0x15ffffff) else intArrayOf(0x110f253a, 0x070f253a)).apply {
                cornerRadius = dp(size / 2).toFloat()
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.INVISIBLE
        } else null
        if (indicator != null) cluster.addView(indicator,
            FrameLayout.LayoutParams(dp(65), dp(size - 6), Gravity.CENTER_VERTICAL or Gravity.LEFT))
        val bar = line().apply { isBaselineAligned = false }
        actions.forEach { action ->
            bar.addView(icon(action.icon, action.name, enabled = action.enabled, opticalSize = if (web) 24 else 28, run = action.run),
                LinearLayout.LayoutParams(0, dp(size), 1f))
        }
        if (indicator != null) bar.doOnLayout {
            val desired = (bar.getChildAt(0).width - dp(3)).coerceAtLeast(dp(32))
            if (indicator.layoutParams.width != desired) indicator.layoutParams = indicator.layoutParams.apply { width = desired }
        }
        cluster.addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (modern) {
            val strip = line()
            strip.addView(cluster, LinearLayout.LayoutParams(0, dp(size), 1f))
            strip.addView(View(this).apply { setBackgroundColor(colors.line) }, 1, dp(22))
            strip.addView(icon("more", b("Menu", "Меню"), opticalSize = if (web) 24 else 28) { menu() },
                dp(size), dp(size))
            val shell = glassPanel(strip, size / 2, source, dock = true)
            val width = minOf(430, (resources.configuration.screenWidthDp - edge * 2).coerceAtLeast(1))
            container.addView(shell, LinearLayout.LayoutParams(dp(width), dp(size)))
            return Dock(container, bar, indicator, listOf(shell.getChildAt(0) as GlassBackdrop))
        }
        val capsule = glassPanel(cluster, size / 2, source, dock = true)
        val menu = glassPanel(icon("more", b("Menu", "Меню"), opticalSize = if (web) 24 else 28) { menu() }.apply {
            minimumHeight = dp(size)
        }, size / 2, source, dock = true)
        val dock = line().apply {
            clipChildren = false
            clipToPadding = false
            addView(capsule, LinearLayout.LayoutParams(0, dp(size), 1f))
            addView(menu, LinearLayout.LayoutParams(dp(size), dp(size)).apply { marginStart = dp(8) })
        }
        val width = minOf(430, (resources.configuration.screenWidthDp - edge * 2).coerceAtLeast(1))
        container.addView(dock, LinearLayout.LayoutParams(dp(width), dp(size)))
        return Dock(container, bar, indicator, listOf(capsule.getChildAt(0) as GlassBackdrop, menu.getChildAt(0) as GlassBackdrop))
    }

    internal fun updateTabMode() {
        ensurePrivacy()
        updatePrimaryDock()
    }

    private fun navigationAction(key: String): DockAction {
        val page = browser.visible
        val enabled = when (key) {
            "back" -> page?.back == true
            "forward" -> page?.forward == true
            else -> true
        }
        val count = if (privateMode) privates.size else list(TAB).size
        return DockAction(actionIcon(key), actionName(key) + if (key == "tabs") " · $count" else "", enabled) {
            when (key) {
                "home" -> if (screen != "home" || privateMode) defaultHome()
                "new" -> newTab()
                "private" -> newTab(private = true)
                "download" -> go("downloads")
                "search" -> addressSheet(active?.let(::tab)?.url.orEmpty())
                "back" -> page?.session?.goBack()
                "forward" -> page?.session?.goForward()
                else -> if (screen != key) go(key)
            }
        }
    }

    private fun updatePrimaryDock() {
        val keys = buttons(LayoutScope.HOME)
        if (primaryDock == null || dockPrivate != privateMode || dockKeys != keys) {
            dockKeys = keys
            primaryDock?.motion?.cancel()
            dockPrivate = privateMode
            chrome.removeAllViews()
            primaryDock = dock(keys.map(::navigationAction), stage, true)
                .also { chrome.addView(it.frame) }
        }
        val dock = requireNotNull(primaryDock)
        val index = keys.indexOf(screen)
        updateDockCount(dock, keys.indexOf("tabs"))
        dock.backdrops.forEach(GlassBackdrop::refresh)
        if (index == dock.selection) return
        dock.selection = index
        for (i in 0 until dock.bar.childCount) dock.bar.getChildAt(i).isSelected = i == index
        dock.motion?.cancel()
        val marker = requireNotNull(dock.marker)
        if (index < 0) {
            marker.visibility = View.INVISIBLE
            dock.position = null
            return
        }
        dock.bar.doOnLayout {
            if (index != dock.selection) return@doOnLayout
            fun center(i: Int) = dock.bar.getChildAt(i).let { it.left + it.width / 2f }
            fun place(value: Float) {
                dock.position = value
                val lower = value.toInt().coerceIn(0, 3)
                val upper = (lower + 1).coerceAtMost(3)
                marker.translationX = center(lower) + (center(upper) - center(lower)) * (value - lower) - marker.layoutParams.width / 2f
            }
            marker.visibility = View.VISIBLE
            val previous = dock.position
            if (previous != null && previous != index.toFloat() && animate()) {
                dock.motion = android.animation.ValueAnimator.ofFloat(previous, index.toFloat()).apply {
                    duration = UI.indicator
                    interpolator = UI.spring
                    addUpdateListener { place(it.animatedValue as Float) }
                    start()
                }
            } else place(index.toFloat())
        }
    }

    private fun updateDockCount(dock: Dock, index: Int = 2) {
        val amount = (if (privateMode) privates else list(TAB)).size
        (dock.bar.getChildAt(index) as Symbol).updateCount(if (amount > 99) "99+" else amount.toString())
    }

    private fun hero(body: LinearLayout, welcome: Boolean, privateHome: Boolean = privateMode) {
        val panel = line(true).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val mark = Mark(this, dark())
        panel.addView(if (privateHome) Symbol(this,"incognito",colors.privateTint,opticalSize=52) else mark, LinearLayout.LayoutParams(dp(if (welcome) 78 else 72), dp(if (welcome) 59 else 55)))
        spacer(panel, if (modern) 14 else 18)
        val title = label(if (privateHome) b("Incognito tab", "Вкладка инкогнито") else "Horizon One", if (modern && !privateHome) 31f else 28f,
            if (privateHome) colors.privateTint else colors.ink, true).apply { gravity = Gravity.CENTER }
        panel.addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        spacer(panel, 6)
        val subtitle = label(if (privateHome) b("Separate site data. No browsing history.", "Отдельные данные сайтов. Без истории посещений.") else "Beyond the ordinary.",
            14f, colors.muted).apply { gravity = Gravity.CENTER }
        panel.addView(subtitle, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        body.addView(panel, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        if (welcome && !welcomedAnimation && animate()) {
            welcomedAnimation = true
            mark.reveal()
            listOf(title, subtitle).forEachIndexed { i, view ->
                view.alpha = 0f
                view.translationY = dp(6).toFloat()
                view.animate().alpha(1f).translationY(0f).setStartDelay(480L + 65L * i)
                    .setDuration(220).setInterpolator(UI.ease).start()
            }
        }
    }

    private fun home() {
        val body = scroll()
        if (modern) pane.background = HorizonLight(colors.bg, if (privateMode) colors.privateTint else colors.accent, dark())
        if (!privateMode) bindWallpaper(pane)
        val bottom = bottomSearch()
        if (bottom) {
            val scroller = body.parent as View
            scroller.layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply {
                bottomMargin = dp(UI.navigation + UI.search + 32)
            }
            pane.addView(bottomSearchView(false), bottomSearchParams())
        }
        populateHome(body, homeLayout(), resources.configuration.screenWidthDp, resources.configuration.screenHeightDp)
    }

    internal fun populateHome(body: LinearLayout, layout: HomeLayout, widthDp: Int, heightDp: Int, preview: Boolean = false) {
        val privateHome = privateMode && !preview
        val tall = heightDp >= 700
        val spacesVisible = layout.folders && list(TAB_FOLDER).isNotEmpty()
        val centered = !privateHome && !layout.shortcuts && !spacesVisible
        val minimal = centered && !layout.name && !layout.slogan
        if (centered) {
            body.gravity = Gravity.CENTER_VERTICAL
            body.setPadding(dp(UI.gutter), dp(8), dp(UI.gutter), dp(UI.navigation + 34))
        }
        if (bottomSearch()) {
            body.setPadding(dp(UI.gutter), dp(16), dp(UI.gutter), dp(12))
        }
        if (privateHome || layout.name && layout.slogan) {
            if (!centered) spacer(body, if (tall) 48 else 20)
            hero(body, false, privateHome)
            if (!bottomSearch()) spacer(body, 29)
        } else {
            if (!centered) spacer(body, if (tall) 48 else 20)
            val logoWidth = if (minimal && heightDp >= 480) 76 else if (heightDp < 420) 48 else 64
            body.addView(Mark(this, dark()), LinearLayout.LayoutParams(dp(logoWidth), dp(logoWidth * 55 / 72)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            })
            if (layout.name || layout.slogan) {
                spacer(body, 16)
                if (layout.name) addText(body, "Horizon One", 28f, bold = true).gravity = Gravity.CENTER
                else addText(body, "Beyond the ordinary.", 14f, muted = true).gravity = Gravity.CENTER
            }
            if (!bottomSearch()) spacer(body, if (heightDp < 420) 18 else if (minimal) 30 else 24)
        }
        if (!bottomSearch()) searchPill(body, preview)
        if (minimal && !bottomSearch()) body.getChildAt(body.childCount - 1).apply {
            layoutParams = LinearLayout.LayoutParams(dp((widthDp - 52).coerceIn(1, 460)), WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            background = interactive(colors.surface, dp(28).toFloat(), colors.ink, colors.line)
        }
        if (privateHome) return
        if (layout.shortcuts) shortcutGrid(body, widthDp, preview)
        if (spacesVisible) spaces(body, preview)
    }

    private fun shortcutGrid(body: LinearLayout, widthDp: Int, preview: Boolean) {
        spacer(body, 20)
        val shortcuts = list(SHORTCUT).sortedBy(Entry::order)
        val size = if (widthDp < 320) 50 else 56
        grid(body, listOf<Entry?>(null) + (if (preview) shortcuts.take(15) else shortcuts), when { widthDp >= 560 -> 6; widthDp < 340 -> 3; else -> 4 }) { item ->
            line(true).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                val graphic = item?.let { siteIconView(it.url, size) } ?: Symbol(this@MainActivity, "new", colors.accent).apply {
                    background = material(colors.surface, dp(15).toFloat())
                }
                if (modern) {
                    graphic.background = material(colors.surface,dp(15).toFloat(),layer=Layer.LENS)
                    graphic.elevation = dp(2).toFloat()
                    graphic.outlineSpotShadowColor = 0x44445069
                }
                addView(graphic, LinearLayout.LayoutParams(dp(size), dp(size)))
                val title = item?.title ?: b("Add", "Добавить")
                addView(label(title, 12f, colors.muted).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(7) })
                minimumHeight = dp(82)
                background = interactive(Color.TRANSPARENT, dp(14).toFloat(), colors.ink)
                setOnClickListener { if (item == null) editShortcut(null) else navigate(item.url) }
                if (item != null) setOnLongClickListener {
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    anchorMenu(this)
                    shortcutOptions(item)
                    true
                }
            }
        }
    }

    private fun spaces(body: LinearLayout, preview: Boolean) {
        val folders = list(TAB_FOLDER).sortedBy(Entry::order)
        val sizes = list(TAB).groupingBy(Entry::folder).eachCount()
        if (folders.isNotEmpty()) {
            spacer(body, 14)
            val section = line()
            section.addView(label(b("Spaces", "Пространства"), 17f, bold = true),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val cards = line(true)
            var squares = setting("spaceLayout", "list") == "grid"
            val toggle = icon("grid", "") {}
            fun populate() {
                cards.removeAllViews()
                toggle.glyph(if (squares) "list" else "grid")
                toggle.contentDescription = if (squares) b("List view", "Список") else b("Grid view", "Сетка")
                val columns = if (!squares || resources.configuration.fontScale > 1.4f) 1
                    else if (folders.size >= 3 && resources.configuration.screenWidthDp >= 376 && resources.configuration.fontScale <= 1f) 3 else 2
                grid(cards, if (preview) folders.take(6) else folders, columns, gap = 10) { folder ->
                    line(squares).apply {
                        gravity = if (squares) Gravity.START else Gravity.CENTER_VERTICAL
                        minimumHeight = dp(if (squares) 96 else 64)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        background = interactive(colors.surface, dp(UI.card).toFloat(), colors.ink)
                        val mark = folderMark()
                        if (squares) {
                            val top = line()
                            top.addView(mark, LinearLayout.LayoutParams(dp(34), dp(34)))
                            top.addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
                            top.addView(Symbol(this@MainActivity, "chevron", colors.muted, opticalSize = 16), LinearLayout.LayoutParams(dp(18), dp(32)))
                            addView(top, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                            spacer(this, 8)
                        } else addView(mark, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) })
                        val text = line(true)
                        addText(text, folder.title, if (squares) 14f else 15f, bold = true).apply {
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                        }
                        spacer(text, 3)
                        addText(text, tabCountLabel(sizes[folder.id] ?: 0), 12f, muted = true)
                        if (squares) addView(text, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                        else {
                            addView(text, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                            addView(Symbol(this@MainActivity, "chevron", colors.muted, opticalSize = 18), LinearLayout.LayoutParams(dp(22), dp(32)))
                        }
                        setOnClickListener { go("tabs", folder = folder.id) }
                    }
                }
            }
            toggle.setOnClickListener {
                squares = !squares
                change("spaceLayout", if (squares) "grid" else "list")
                populate()
            }
            section.addView(toggle)
            body.addView(section)
            body.addView(cards)
            populate()
        }
    }

    internal fun bottomSearch() = setting("home.position", "top") == "bottom"

    internal fun bottomSearchParams() = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
        bottomMargin = dp(UI.navigation + 24)
        marginStart = dp(UI.gutter)
        marginEnd = dp(UI.gutter)
    }

    internal fun bottomSearchView(preview: Boolean) = line(true).also { searchPill(it, preview) }

    private fun searchPill(body: LinearLayout, preview: Boolean) {
        val search = line().apply {
            setPadding(dp(6), 0, dp(3), 0)
            background = interactive(colors.surface, dp(16).toFloat(), colors.ink, colors.line, Layer.FIELD)
            if (modern) {
                elevation = dp(4).toFloat()
                outlineSpotShadowColor = 0x44334365
                outlineAmbientShadowColor = 0x44334365
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(9),0,dp(4),0)
            }
            minimumHeight = dp(UI.search)
            setOnClickListener { addressSheet("") }
        }
        search.addView(Symbol(this, "search", colors.muted), LinearLayout.LayoutParams(dp(41), dp(48)))
        search.addView(label(b("Search or enter address", "Поиск или адрес"), 15f, colors.muted).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val indicator = FrameLayout(this).apply {
            background = interactive(Color.TRANSPARENT, dp(15).toFloat(), colors.ink)
            if (modern) background = android.graphics.drawable.InsetDrawable(
                material(colors.raised,dp(17).toFloat(),layer=Layer.LENS),dp(5))
            setOnClickListener { engineOptions() }
        }
        if (preview) indicator.addView(engineBadge(engineName()), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        else {
            engineIndicator = indicator
            refreshEngineSelection()
        }
        search.addView(indicator, LinearLayout.LayoutParams(dp(48), dp(48)))
        body.addView(search, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun welcome() {
        val body = scroll()
        fun next(title: String = b("Continue", "Продолжить"), action: () -> Unit) =
            body.addView(button(title, true, action), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        fun advance() {
            motionDirection = 1
            welcomeStep++
            render(true)
        }
        if (welcomeStep == 0) {
            body.addView(View(this), LinearLayout.LayoutParams(1, 0, 4f))
            spacer(body, 16)
            hero(body, true)
            spacer(body, 16)
            addText(body, b("A space for your browsing, tabs and bookmarks.",
                "Ваше пространство для сайтов, вкладок и закладок."), 15f, muted = true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), 0, dp(12), 0)
            }
            spacer(body, 28)
            body.addView(View(this), LinearLayout.LayoutParams(1, 0, 3f))
            next(action = ::advance)
        } else {
            val header = line()
            header.addView(icon("back", b("Back", "Назад")) { back() })
            header.addView(label(when (welcomeStep) {
                1 -> b("Appearance", "Оформление")
                2 -> b("Search engine", "Поисковая система")
                else -> b("Default browser", "Браузер по умолчанию")
            }, 25f, bold = true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            body.addView(header)
            val sectionDetail = when (welcomeStep) {
                1 -> b("Choose how Horizon One looks.", "Выберите оформление Horizon One.")
                2 -> b("Choose where address bar searches go.", "Выберите, куда отправлять запросы из адресной строки.")
                else -> b("Choose how Android opens links.", "Укажите, как Android будет открывать ссылки.")
            }
            addText(body, sectionDetail, 15f, muted = true).setPaddingRelative(dp(10), dp(7), dp(10), 0)
            body.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
            spacer(body, 20)
            when (welcomeStep) {
                1 -> {
                    val modes = listOf("system" to b("System", "Системная"),
                        "light" to b("Light", "Светлая"), "dark" to b("Dark", "Тёмная"))
                    grid(body, modes, 3) { (mode, title) ->
                        val isDark = mode == "dark" || mode == "system" && systemDark()
                        val scheme = Palette.forTheme(isDark)
                        val chosen = setting("theme", "system") == mode
                        line(true).apply {
                            gravity = Gravity.CENTER_HORIZONTAL
                            setPadding(dp(5), dp(10), dp(5), dp(10))
                            background = interactive(if (chosen) colors.selected else colors.surface,
                                dp(16).toFloat(), colors.ink, if (chosen) colors.accent else colors.line)
                            val preview = line(true).apply {
                                gravity = Gravity.CENTER_HORIZONTAL
                                background = shape(scheme.bg, dp(9).toFloat(), scheme.line)
                                setPadding(dp(4), dp(8), dp(4), dp(5))
                                addView(Mark(this@MainActivity, isDark), LinearLayout.LayoutParams(dp(27), dp(22)))
                                spacer(this, 8)
                                addView(View(this@MainActivity).apply {
                                    background = shape(scheme.selected, dp(4).toFloat())
                                }, LinearLayout.LayoutParams(MATCH_PARENT, dp(8)))
                            }
                            preview.addView(View(this@MainActivity), LinearLayout.LayoutParams(1, 0, 1f))
                            val miniBar = line().apply {
                                gravity = Gravity.CENTER
                                background = shape(scheme.surface, dp(7).toFloat())
                                for (glyph in listOf("home", "new", "tabs", "saved")) {
                                    addView(Symbol(this@MainActivity, glyph, scheme.ink, opticalSize = 9),
                                        LinearLayout.LayoutParams(0, dp(14), 1f))
                                }
                            }
                            preview.addView(miniBar, LinearLayout.LayoutParams(MATCH_PARENT, dp(14)))
                            addView(preview, LinearLayout.LayoutParams(dp(60), dp(93)))
                            spacer(this, 8)
                            addView(label(title, 13f, bold = chosen).apply { gravity = Gravity.CENTER })
                            isSelected = chosen
                            setOnClickListener {
                                if (!chosen) { change("theme", mode); render() }
                            }
                        }
                    }
                    spacer(body, 18)
                    next(action = ::advance)
                }
                2 -> {
                    val choices = line(true).apply { background = material(colors.surface, dp(16).toFloat()) }
                    val markers = mutableMapOf<String, View>()
                    Address.engines.keys.forEach { name ->
                        val chosen = setting("engine", "Google") == name
                        val option = line().apply {
                            minimumHeight = dp(48)
                            background = interactive(Color.TRANSPARENT, dp(13).toFloat(), colors.ink)
                            setPaddingRelative(dp(6), 0, dp(10), 0)
                            isSelected = chosen
                        }
                        option.addView(engineBadge(name), LinearLayout.LayoutParams(dp(40), dp(44)))
                        option.addView(label(name, 15f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                        val check = Symbol(this, "check", colors.accent).apply {
                            visibility = if (chosen) View.VISIBLE else View.INVISIBLE
                        }
                        markers[name] = check
                        option.addView(check, LinearLayout.LayoutParams(dp(28), dp(32)))
                        option.setOnClickListener {
                            if (option.isSelected) return@setOnClickListener
                            change("engine", name)
                            markers.forEach { (key, marker) ->
                                (marker.parent as View).isSelected = key == name
                                marker.visibility = if (key == name) View.VISIBLE else View.INVISIBLE
                            }
                        }
                        choices.addView(option)
                    }
                    body.addView(choices)
                    spacer(body, 16)
                    next(action = ::advance)
                }
                else -> {
                    val preview = line(true).apply {
                        background = material(colors.surface, dp(22).toFloat(), colors.line)
                        setPaddingRelative(dp(10), dp(14), dp(10), dp(12))
                    }
                    empty(preview, b("Open links in Horizon One", "Открывайте ссылки в Horizon One"),
                        b("You can change your default browser at any time in Android settings.",
                            "Браузер по умолчанию можно изменить в настройках Android."), "site")
                    body.addView(preview)
                    spacer(body, 20)
                    next(b("Set as default", "Назначить по умолчанию")) { browserRole() }
                    spacer(body, 8)
                }
            }
            body.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        }
        spacer(body, 8)
        body.addView(label(if (welcomeStep == 3) b("Start browsing", "Начать пользоваться")
            else b("Skip setup", "Пропустить настройку"), 14f, colors.accent, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(UI.touch)
            setOnClickListener { finishWelcome() }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    internal fun setSettingValue(key: String, value: String) {
        settingValues[key]?.text = value
    }

    internal var updateSuggestionSetting: (() -> Unit)? = null

    internal fun refreshEngineSelection() {
        val engine = engineName()
        updateSuggestionSetting?.invoke()
        setSettingValue("engine", engine)
        engineIndicator?.apply {
            removeAllViews()
            contentDescription = b("Search engine", "Поисковая система") + " · " + engine
            addView(engineBadge(engine), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
    }

    internal fun engineBadge(name: String, iconDp: Int = 20): View {
        val badge = FrameLayout(this)
        val resource = when (name) {
            "Google" -> R.drawable.engine_google
            "Bing" -> R.drawable.engine_bing
            "Yahoo" -> R.drawable.engine_yahoo
            "Яндекс" -> R.drawable.engine_yandex
            "DuckDuckGo" -> R.drawable.engine_duckduckgo
            "Brave Search" -> R.drawable.engine_brave
            "Startpage" -> R.drawable.engine_startpage
            else -> null
        }
        val graphic = if (resource == null) Symbol(this, "search", colors.accent)
        else android.widget.ImageView(this).apply {
            setImageResource(resource)
            when (name) {
                "DuckDuckGo" -> setColorFilter(if (dark()) 0xffffa38a.toInt() else 0xffbc452b.toInt())
                "Brave Search" -> setColorFilter(if (dark()) 0xffffaa87.toInt() else 0xffb24425.toInt())
                "Startpage" -> setColorFilter(if (dark()) 0xffaea7fa.toInt() else 0xff5148a1.toInt())
            }
        }
        badge.addView(graphic, FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER))
        return badge
    }

    private var welcomedAnimation = false
    private var welcomeStep = 0
    private var chromeHidden = false
    private var screenScroll: ScrollView? = null
    private var renderedScreen: String? = null
    internal val previews = TabPreviews()
    private val pageMotion = PageMotion()
    internal var updateTabSelection: (() -> Unit)? = null
    internal var refreshTabs: (() -> Unit)? = null

    private fun finishWelcome() {
        if (screen != "welcome") return
        val resume = setting("welcome", "false") == "true" && setting("restore", "true") == "true"
        change("welcome", "true")
        val link = pendingLink
        pendingLink = null
        val restored = setting("active", "").takeIf { resume && tab(it)?.url?.isNotEmpty() == true }
        if (link != null && newTab(link, private = false)) return
        if (restored != null) openTab(restored) else go("home")
    }

    private fun web() {
        val item = active?.let(::tab) ?: return
        if (!browser.select(item, privateMode)) {
            notice(b("Android System WebView is unavailable for this tab", "Android System WebView недоступен для этой вкладки"))
            defaultHome()
            return
        }
        if (browser.visible?.crashed == false) {
            val view = browser.view()
            (view.parent as? FrameLayout)?.removeView(view)
            rail.setBackgroundColor(if (privateMode) androidx.core.graphics.ColorUtils.blendARGB(
                colors.surface, colors.privateTint, .16f) else colors.surface)
            pane.outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, outline: android.graphics.Outline) {
                    val radius = dp(8)
                    outline.setRoundRect(0, -radius, v.width, v.height, radius.toFloat())
                }
            }
            pane.clipToOutline = !immersive
            pane.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        controlsSnapshot = -1L
        chromeHidden = false
        updateWeb()
    }

    internal fun displayAddress(url: String): String = runCatching {
        val uri = java.net.URI(url)
        (uri.host ?: uri.rawAuthority ?: url) + if (uri.port > 0) ":${uri.port}" else ""
    }.getOrDefault(url)

    private fun updateWeb() {
        if (screen != "web" || isDestroyed) return
        val page = browser.visible ?: return
        if (page.id != active) return
        val count = if (privateMode) privates.size else list(TAB).size
        val snapshot = (count.toLong() shl 3) or (if (page.back) 1L else 0L) or
            (if (page.forward) 2L else 0L) or (if (privateMode) 4L else 0L)
        if (snapshot != controlsSnapshot && !immersive) {
            controlsSnapshot = snapshot
            chrome.removeAllViews()
            val keys = buttons(LayoutScope.WEB)
            val controls = dock(keys.map(::navigationAction), null, false)
            updateDockCount(controls, keys.indexOf("tabs"))
            val search = keys.indexOf("search")
            if (search >= 0) controls.bar.getChildAt(search).setOnLongClickListener { pageInfo(page); true }
            progress = LoadLine(this)
            chrome.setBackgroundColor(if (privateMode) androidx.core.graphics.ColorUtils.blendARGB(
                colors.surface, colors.privateTint, .16f) else colors.surface)
            if (privateMode && search >= 0) controls.bar.getChildAt(search).contentDescription =
                b("Private search or address", "Приватный поиск или адрес")
            chrome.addView(progress, LinearLayout.LayoutParams(MATCH_PARENT, dp(2)).apply {
                leftMargin = dp(8)
                rightMargin = dp(8)
            })
            chrome.addView(controls.frame, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        if (page.progress < 100 || page.failure != 0) revealControls()
        progress?.update(page.progress, page.failure != 0)
        if (page.failure != 0 && errorView?.parent != pane) {
            val item = tab(page.id) ?: return
            val error = line(true).apply {
                gravity = Gravity.CENTER
                setBackgroundColor(colors.bg)
                setPadding(dp(26), dp(26), dp(26), dp(26))
            }
            val security = page.failure == SECURITY_ERROR
            val blocked = page.failure == SAFE_BROWSING_ERROR
            val timeout = page.failure == TIMEOUT_ERROR
            val symbol = if (security) "lock" else if (blocked) "shield" else "pageError"
            error.addView(Symbol(this, symbol, colors.accent, opticalSize = 42),
                LinearLayout.LayoutParams(dp(54), dp(54)))
            spacer(error, 14)
            val title = when {
                security -> b("Connection isn’t secure", "Небезопасное соединение")
                blocked -> b("Page blocked", "Страница заблокирована")
                timeout -> b("Connection timed out", "Время ожидания истекло")
                else -> b("Page unavailable", "Страница недоступна")
            }
            val message = when {
                security -> b("The site’s certificate could not be verified.", "Не удалось проверить сертификат сайта.")
                blocked -> b("This page was blocked for your safety.", "Браузер заблокировал страницу для вашей безопасности.")
                timeout -> b("The site took too long to respond. Try again later.", "Сайт не ответил вовремя. Попробуйте позже.")
                else -> b("Check your connection or try again later.", "Проверьте подключение к интернету или попробуйте позже.")
            }
            error.addView(label(title, 22f, colors.ink, true).apply {
                gravity = Gravity.CENTER
                maxWidth = dp(360)
            })
            spacer(error, 8)
            error.addView(label(message, 15f, colors.muted).apply {
                gravity = Gravity.CENTER
                maxWidth = dp(308)
                setLineSpacing(dp(3).toFloat(), 1f)
            })
            spacer(error, 24)
            error.addView(button(b("Try again", "Повторить"), true) {
                tab(item.id)?.url?.let { browser.retry(page, it) }
            }.apply { minWidth = dp(144) }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            val container = ScrollView(this).apply {
                isFillViewport = true
                setBackgroundColor(colors.bg)
                addView(error, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            errorView = container
            pane.addView(container, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        } else if (page.failure == 0) {
            errorView?.let { pane.removeView(it) }
            errorView = null
        }
    }

    internal fun editingPage(): Boolean =
        ::root.isInitialized && ViewCompat.getRootWindowInsets(root)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    internal fun scrollChrome(show: Boolean) {
        if (immersive || setting("autoHide", "true") != "true" || addressOverlay != null || screen != "web") return
        if (show) revealControls()
        else if (!chromeHidden && browser.visible?.progress == 100 &&
            browser.visible?.session?.canScrollVertically(1) == true) moveControls(true)
    }

    private var controlMotion: android.animation.ValueAnimator? = null

    private fun revealControls() {
        if (chromeHidden) moveControls(false)
    }

    private fun moveControls(hide: Boolean) {
        val panel = chrome
        val params = panel.layoutParams as? LinearLayout.LayoutParams ?: return
        controlMotion?.cancel()
        chromeHidden = hide
        val end = if (hide) -panel.height else 0
        fun place(offset: Int) {
            params.bottomMargin = offset
            panel.requestLayout()
        }
        if (!animate() || end == params.bottomMargin) return place(end)
        controlMotion = android.animation.ValueAnimator.ofInt(params.bottomMargin, end).apply {
            duration = UI.control
            interpolator = UI.ease
            addUpdateListener { place(it.animatedValue as Int) }
            start()
        }
    }

    private fun pageInfo(page: Page) {
        val url = tab(page.id)?.url ?: return
        val body = line(true)
        informationSection(body, if (page.secure) b("HTTPS connection", "Соединение HTTPS")
            else b("Unverified connection", "Соединение не подтверждено"), url)
        row(body, b("Copy address", "Копировать адрес"), symbol = "copy") { sheet?.dismiss(); copy(url) }
        row(body, b("Edit address", "Изменить адрес"), symbol = "search") { sheet?.dismiss(); addressSheet(url) }
        if (!page.crashed && browser.completeClearAvailable() && Address.web(url)!=null) row(body,b("Clear site data","Очистить данные сайта"),symbol="trash") {
            sheet?.dismiss()
            if (!page.crashed && browser.visible===page) clearSite(page)
        }
        showSheet(displayAddress(url), body)
    }

    internal fun fullScreen(page: Page) {
        if (page != browser.visible) return
        immersive = page.fullScreen
        pip.fullScreen(page)
        pane.clipToOutline = !immersive
        val bars = WindowInsetsCompat.Type.systemBars()
        val controller = WindowCompat.getInsetsController(window, root)
        if (immersive) {
            controlMotion?.cancel()
            chrome.visibility = View.GONE
            page.custom?.let { root.addView(it, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(bars)
        } else {
            controller.show(bars)
            chrome.visibility = View.VISIBLE
            moveControls(false)
            controlsSnapshot = -1L
            updateWeb()
        }
        root.requestApplyInsets()
    }

    internal fun engineName() = setting("engine", "Google").let { if (it == "custom") b("Custom", "Своя") else it }

    internal fun addressSheet(url: String) {
        if (addressOverlay != null) return
        val overlay = line(true).apply {
            setBackgroundColor(colors.bg)
            setPadding(dp(UI.gutter), dp(10), dp(UI.gutter), 0)
            isClickable = true
        }
        if (screen == "web") revealControls()
        addressOverlay = overlay
        rail.visibility = View.INVISIBLE
        if (screen in primaryScreens) chrome.visibility = View.INVISIBLE
        root.addView(overlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val entry = line()

        val pill = line().apply {
            background = material(colors.surface, dp(17).toFloat(), colors.line, Layer.FIELD)
        }
        val editor = field(b("Search or enter address", "Поиск или адрес"), url).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            if (privateMode) {
                isSaveEnabled = false
                importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO
            }
            setPaddingRelative(0, dp(8), 0, dp(8))
            background = null
        }
        pill.addView(engineBadge(setting("engine", "Google")), LinearLayout.LayoutParams(dp(40), dp(48)))
        pill.addView(editor, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val clear = icon("close", b("Clear address", "Очистить адрес")) { editor.text.clear() }
        clear.visibility = if (url.isEmpty()) View.GONE else View.VISIBLE
        pill.addView(clear)
        entry.addView(pill, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        entry.addView(label(b("Cancel", "Отмена"), 14f, colors.accent, true).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPaddingRelative(dp(12), 0, 0, 0)
            setOnClickListener { closeAddress() }
        })
        overlay.addView(entry, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        spacer(overlay, 12)
        val results = line(true)
        val resultsScroll = ScrollView(this).apply { addView(results) }
        overlay.addView(resultsScroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        editor.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_GO) {
                submitAddress(editor.text.toString())
                true
            } else false
        }
        editor.setOnKeyListener { _, key, event ->
            if (key != KeyEvent.KEYCODE_ENTER && key != KeyEvent.KEYCODE_NUMPAD_ENTER) false
            else {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) submitAddress(editor.text.toString())
                true
            }
        }
        val primary = line(true)
        val suggestions = line(true)
        val matches = line(true)
        results.addView(primary)
        results.addView(suggestions)
        results.addView(matches)
        val engine = setting("engine", "Google")
        val remote = SearchSuggestions()
        val permission = "suggestions.$engine"
        var lookup: Runnable? = null
        var revision = 0

        fun heading(parent: LinearLayout, text: String) {
            addText(parent, text, 13f, muted = true, bold = true)
                .setPaddingRelative(dp(10), dp(16), dp(10), dp(6))
        }

        fun update(input: String) {
            val token = ++revision
            val query = input.trim()
            clear.visibility = if (input.isEmpty()) View.GONE else View.VISIBLE
            lookup?.let(editor::removeCallbacks)
            remote.cancel()
            primary.removeAllViews()
            suggestions.removeAllViews()
            resultsScroll.scrollTo(0, 0)
            val address = Address.direct(query)
            if (query.isNotEmpty()) {
                val detail = if (address != null) b("Open website", "Открыть сайт") else engineName()
                row(primary, query, detail, if (address != null) "site" else "search") {
                    submitAddress(query)
                }
            }
            if (privateMode) {
                if (query.isEmpty()) row(primary, b("Private search", "Приватный поиск"),
                    b("Suggestions are off. Search with ", "Подсказки отключены. Поиск через ") + engineName(), "incognito") {
                    editor.requestFocus()
                    WindowCompat.getInsetsController(window, editor).show(WindowInsetsCompat.Type.ime())
                }
                return
            }
            if (address == null && setting(permission, "false") == "true") {
                remote.request(engine, query) { values ->
                    if (revision == token && addressOverlay === overlay && values.isNotEmpty()) {
                        heading(suggestions, engineName())
                        values.forEach { value ->
                            row(suggestions, value, symbol = "search") {
                                val template = Address.engines[engine] ?: return@row
                                if (addressOverlay !== overlay) return@row
                                val target = Address.search(value, template) ?: return@row
                                closeAddress()
                                navigate(target)
                            }
                        }
                    }
                }
            }
            lookup = Runnable {
                if (token != revision || addressOverlay !== overlay) return@Runnable
                val saved = list(BOOKMARK).asSequence()
                    .filter { it.title.contains(query, true) || it.url.contains(query, true) }
                    .sortedByDescending { it.title.startsWith(query, true) }
                    .distinctBy { it.url }.take(3).toList()
                db({ store.visits(query, null, 16) }) { visits ->
                    if (addressOverlay !== overlay || token != revision) return@db
                    val recent = visits.distinctBy { it.url }
                        .filterNot { visit -> saved.any { it.url == visit.url } }.take(5)
                    matches.removeAllViews()
                    fun result(title: String, target: String) {
                        row(matches, pageLabel(title, target), displayAddress(target), favicon = target) {
                            submitAddress(target)
                        }
                    }
                    if (saved.isNotEmpty()) heading(matches, b("Bookmarks", "Закладки"))
                    saved.forEach { result(it.title, it.url) }
                    if (recent.isNotEmpty()) heading(matches, b("Recent pages", "Недавние страницы"))
                    recent.forEach { result(it.title, it.url) }
                    if (query.isEmpty() && saved.isEmpty() && recent.isEmpty()) {
                        heading(matches, b("Search with ", "Поиск через ") + engineName())
                        if (SearchSuggestions.supports(engine) && setting(permission, "false") != "true") {
                            row(matches, b("Enable online suggestions", "Включить сетевые подсказки"),
                                b("Send partial queries to ", "Отправлять вводимый текст в ") + engineName(), "search") {
                                change(permission, "true")
                                update(editor.text.toString())
                            }
                        } else {
                            row(matches, b("Choose search engine", "Выбрать поисковую систему"), symbol = "search") {
                                closeAddress()
                                engineOptions()
                            }
                        }
                    }
                }
            }.also { editor.postDelayed(it, if (query.isEmpty()) 0L else 65L) }
        }
        overlay.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                revision++
                lookup?.let(editor::removeCallbacks)
                remote.cancel()
            }
        })
        editor.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = Unit
            override fun onTextChanged(value: CharSequence?, start: Int, before: Int, count: Int) {
                update(value?.toString().orEmpty())
            }
        })
        update(url)
        editor.isFocusableInTouchMode = true
        editor.requestFocus()
        editor.selectAll()
        if (animate()) {
            entry.translationY = dp(9).toFloat()
            entry.animate().translationY(0f).setDuration(UI.control).setInterpolator(UI.ease).start()
        }
        editor.post {
            if (addressOverlay === overlay && editor.hasFocus()) {
                getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    .showSoftInput(editor, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                WindowCompat.getInsetsController(window, editor).show(WindowInsetsCompat.Type.ime())
            }
        }
    }

    private fun closeAddress() {
        val overlay = addressOverlay ?: return
        addressOverlay = null
        WindowCompat.getInsetsController(window, overlay).hide(WindowInsetsCompat.Type.ime())
        root.removeView(overlay)
        rail.visibility = View.VISIBLE
        if (screen in primaryScreens) chrome.visibility = View.VISIBLE
    }

    private fun submitAddress(query: String) {
        if (addressOverlay == null) return
        val resolved = Address.resolve(query, setting("engine", "Google"), setting("custom", ""))
        if (resolved == null) notice(b("Enter a valid web address or search", "Введите корректный адрес или поисковый запрос"))
        else {
            closeAddress()
            navigate(resolved)
        }
    }

    internal fun navigate(url: String) {
        val item = active?.let(::tab)
        if (item == null || privates.any { it.id == item.id } != privateMode) {
            newTab(url, private = privateMode)
            return
        }
        put(item.copy(url = url, title = ""), privateMode)
        val live = browser.get(item.id)
        if (live == null) {
            browser.replaceSleepingTarget(item.id)
            go("web")
            browser.visible?.lastRecorded = ""
        } else {
            if (screen != "web" || browser.visible !== live) go("web")
            if (browser.visible === live) {
                pageMotion.cancel()
                revealControls()
                browser.retry(live, url)
            }
        }
    }

    internal fun defaultHome() {
        if (privateMode) {
            val item = privates.firstOrNull { it.id == active } ?: privates.firstOrNull()
            active = item?.id
            if (item != null && (item.url.isNotEmpty() || browser.get(item.id) != null)) {
                browser.close(item.id)
                put(item.copy(url = "", title = "", extra = ""), private = true)
            }
            if (screen != "home") go("home")
            return
        }
        active = null
        privateMode = false
        change("active", "")
        go("home")
    }

    internal fun menu() {
        val page = browser.visible
        val item = active?.let(::tab)
        val actions = mutableListOf<Triple<String, String, () -> Unit>>()
        if (screen == "web" && page != null && item != null) {
            actions += Triple(if (page.secure) "lock" else "site", displayAddress(item.url)) { pageInfo(page) }
            if (page.progress < 100) actions += Triple("stop", b("Stop", "Остановить")) {
                page.session.stopLoading()
                page.progress = 100
                progress?.update(0, true)
                pageChanged(page)
            }
            else actions += Triple("refresh", b("Reload", "Обновить")) {
                if (page.failure != 0) browser.retry(page, item.url) else page.session.reload()
            }
            actions += Triple("cookie", b("Content blocking", "Блокировка контента")) { blockingOptions(page) }
            if (!page.crashed && browser.completeClearAvailable() && Address.web(item.url) != null)
                actions += Triple("trash", b("Clear site data","Очистить данные сайта")) { clearSite(page) }
            actions += Triple("search", b("Find on page", "Найти на странице")) { findPage(page) }
            if (!page.crashed && page.failure == 0) {
                actions += Triple("media", b("Download video", "Скачать видео")) { videoPanel(page) }
                if (!page.private) actions += Triple("archive", b("Save page offline", "Сохранить страницу офлайн")) { saveOffline(page) }
            }
            actions += Triple("copy", b("Copy address", "Копировать адрес")) { copy(item.url) }
            actions += Triple("share", b("Share link", "Поделиться ссылкой")) { shareText(item.url) }
            if (!privateMode) actions += Triple("shortcut", b("Add shortcut", "Добавить ярлык")) { addPageShortcut(item) }
            if (!privateMode) actions += Triple("saved", b("Add bookmark", "Добавить закладку")) { editBookmark(null, item) }
            if (!page.crashed) {
                val layout = if (page.desktop) b("Mobile layout", "Мобильная версия") else b("Desktop layout", "Версия для ПК")
                actions += Triple("desktop", layout) { browser.switchDesktop(page) }
            }
            if (!privateMode) actions += Triple("popup", b("Open in another browser", "Открыть в другом браузере")) { openExternalBrowser(item.url) }
        }
        val scope = if (screen == "web") LayoutScope.WEB else LayoutScope.HOME
        val keys = buttons(scope)
        if ("home" !in keys && (screen != "home" || privateMode)) actions += Triple("home", b("Home", "Главная")) { defaultHome() }
        if (privates.isNotEmpty()) actions += Triple("incognito", b("End private session", "Завершить приватный сеанс")) {
            confirm(b("Close all private tabs?", "Закрыть все приватные вкладки?"), "") {
                endIncognito()
            }
        }
        if ("saved" !in keys && screen != "saved") actions += Triple("saved", b("Bookmarks", "Закладки")) { go("saved") }
        if (scope == LayoutScope.HOME && !privateMode) actions += Triple("archive", b("Offline pages", "Офлайн-страницы")) { go("offline") }
        if (scope == LayoutScope.HOME) actions += Triple("sliders", b("Personalization", "Персонализация")) { go("personalization") }
        if ("settings" !in keys) actions += Triple("settings", b("Settings", "Настройки")) { go("settings") }
        for (key in scope.defaults - keys.toSet()) {
            if (key == "home" || key == "saved") continue
            val action = navigationAction(key)
            if (action.enabled) actions.add(0, Triple(action.icon, action.name, action.run))
        }
        val quick = listOf("private", "history", "download").filterNot { it in keys }.map {
            val action = navigationAction(it)
            MenuAction(action.name, action.icon, 0, run = action.run)
        }
        contextActions("", quick + actions.map { (glyph, title, run) ->
            MenuAction(title, glyph, if (glyph in listOf("home", "settings", "saved")) 2 else 1, glyph == "incognito" || glyph == "trash", run)
        })
    }

    internal fun linkMenu(url: String) = contextActions(displayAddress(url), listOf(
        MenuAction(b("Open in new tab", "Открыть в новой вкладке"), "new") { newTab(url, active?.let(::tab)?.folder.orEmpty()) },
        MenuAction(b("Open in background tab", "Открыть в фоновой вкладке"), "behind") { newTab(url, active?.let(::tab)?.folder.orEmpty(), background = true) },
        MenuAction(b("Copy link", "Копировать ссылку"), "copy", 1) { copy(url) },
        MenuAction(b("Share link", "Поделиться ссылкой"), "share", 1) { shareText(url) }
    ))

    private fun findPage(page: Page) {
        val box = line(true)
        val field = field(b("Find on page", "Найти на странице"))
        box.addView(field)
        val counter = addText(box, "", 14f, muted = true)
        val nav = line()
        if (page.crashed) return
        var previous = ""
        fun find(forward: Boolean) {
            val query = field.text.toString()
            if (query.isEmpty()) return
            if (previous != query) {
                previous = query
                page.session.findAllAsync(query)
            } else page.session.findNext(forward)
        }
        page.session.setFindListener { match, total, ready ->
            if (ready) counter.text = if (total > 0) "${match + 1}/$total" else b("No matches", "Совпадений нет")
        }
        nav.addView(button(b("Previous", "Предыдущее")) { find(false) })
        nav.addView(button(b("Next", "Следующее")) { find(true) })
        box.addView(nav)
        showSheet(b("Find on page", "Найти на странице"), box) {
            if (!page.crashed) {
                page.session.setFindListener(null)
                page.session.clearMatches()
            }
        }
        field.setOnEditorActionListener { _, _, _ -> find(true); true }
    }

    private fun openExternalBrowser(url: String) {
        val address = Address.web(url) ?: return
        confirm(b("Open in another browser?", "Открыть в другом браузере?"), displayAddress(address), danger = false) {
            val view = Intent(Intent.ACTION_VIEW, Uri.parse(address)).addCategory(Intent.CATEGORY_BROWSABLE)
            val browserIntent = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER)
            val targets = packageManager.queryIntentActivities(browserIntent, 0)
                .map { it.activityInfo.packageName }.distinct().filter { it != packageName }
                .mapNotNull { pkg ->
                    Intent(view).setPackage(pkg).resolveActivity(packageManager)?.let { Intent(view).setPackage(pkg) }
                }
            if (targets.isEmpty()) notice(b("No other browser is available", "Другой браузер не найден"))
            else launch(Intent.createChooser(targets.first(), null).putExtra(Intent.EXTRA_INITIAL_INTENTS, targets.drop(1).toTypedArray()))
        }
    }

    internal fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Horizon One", text))
    }

    internal fun shareText(text: String) = launch(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

    internal fun launch(intent: Intent) {
        runCatching { startActivity(intent) }.onFailure { notice(b("No compatible app", "Нет подходящего приложения")) }
    }

    internal fun external(uri: Uri) {
        confirm(b("Open another app?", "Открыть другое приложение?"), uri.scheme.orEmpty(), danger = false) {
            launch(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        }
    }

    internal fun sitePermission(uri: String, permission: String, reply: (Boolean) -> Unit) {
        confirm(permission, displayAddress(uri), { reply(false) }, danger = false) { reply(true) }
    }

    internal fun siteAlert(message: String, close: () -> Unit) {
        val box = line(true)
        addText(box, message.take(4096))
        spacer(box, 10)
        box.addView(button(b("Close", "Закрыть")) { sheet?.dismiss() })
        showSheet(b("Message from site", "Сообщение сайта"), box, onDismiss = close)
    }

    internal fun androidPermissions(names: List<String>, reply: (Boolean) -> Unit) {
        if (permissions != null) { reply(false); return }
        if (names.all { checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }) {
            reply(true)
            return
        }
        permissions = reply
        requestPermissions(names.toTypedArray(), 324)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 905) {
            if (privates.isNotEmpty()) IncognitoNotification.show(this)
            return
        }
        if (requestCode == 324) {
            val reply = this.permissions
            this.permissions = null
            reply?.invoke(grantResults.isNotEmpty() && grantResults.all { it == android.content.pm.PackageManager.PERMISSION_GRANTED })
        }
    }

    internal fun pick(intent: Intent, result: (Intent?) -> Unit) {
        if (picked != null) { result(null); return }
        picked = result
        try {
            startActivityForResult(intent, 420)
        } catch (_: android.content.ActivityNotFoundException) {
            picked = null
            result(null)
            notice(b("No file picker is available", "Системный выбор файлов недоступен"))
        }
    }

    @Deprecated("The Activity API delivers document and role results")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 420) {
            val result = picked
            picked = null
            result?.invoke(data.takeIf { resultCode == RESULT_OK })
        }
        if (requestCode == 421 && ready) render()
    }

    internal fun browserRole() {
        val manager = getSystemService(RoleManager::class.java)
        if (!manager.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
            notice(b("Browser role is unavailable", "Роль браузера недоступна"))
            return
        }
        if (manager.isRoleHeld(RoleManager.ROLE_BROWSER)) notice(b("Horizon One is your default browser", "Horizon One уже используется по умолчанию"))
        else startActivityForResult(manager.createRequestRoleIntent(RoleManager.ROLE_BROWSER), 421)
    }

    internal fun showSheet(title: String, body: LinearLayout, anchor: View? = null, onDismiss: () -> Unit = {}) {
        sheet?.dismiss()
        val dialog = Dialog(this)
        sheet = dialog
        val anchored = anchor?.isAttachedToWindow == true
        val panel = line(true).apply {
            setPadding(dp(if (anchored) 8 else 14), dp(if (anchored) 6 else 9),
                dp(if (anchored) 8 else 14), dp(if (anchored) 6 else 12))
        }
        val surface = glassPanel(panel, if (anchored) 20 else UI.floating, root)
        val backdrop = surface.getChildAt(0) as GlassBackdrop
        var exiting = false
        fun dismissWithMotion() {
            if (!animate() || !surface.isLaidOut) { dialog.dismiss(); return }
            if (exiting) return
            exiting = true
            surface.animate().cancel()
            val animation = surface.animate().alpha(0f).setDuration(if (anchored) 125 else 185)
                .setInterpolator(UI.ease).withEndAction { dialog.dismiss() }
            if (anchored) animation.scaleX(.97f).scaleY(.97f)
            else animation.translationY(dp(30).toFloat())
            animation.start()
        }

        if (title.isNotBlank()) {
            if (anchored) {
                addText(panel, title.take(120), 12f, muted = true, bold = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPaddingRelative(dp(12), dp(8), dp(12), dp(6))
                }
            } else {
                val header = line().apply { setPaddingRelative(dp(7), 0, 0, 0) }
                header.addView(label(title.take(200), 19f, bold = true).apply {
                    setPaddingRelative(dp(3), dp(10), dp(8), dp(10))
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                header.addView(icon("close", b("Close", "Закрыть")) { dismissWithMotion() })
                panel.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                var dragStart = 0f
                header.setOnTouchListener { _, event ->
                    when (event.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> { dragStart = event.rawY; true }
                        android.view.MotionEvent.ACTION_MOVE -> {
                            if (animate()) surface.translationY = (event.rawY - dragStart).coerceIn(0f, dp(100).toFloat())
                            true
                        }
                        android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                            if (event.actionMasked == android.view.MotionEvent.ACTION_UP && event.rawY - dragStart > dp(54)) dismissWithMotion()
                            else surface.animate().translationY(0f).setDuration(UI.control).setInterpolator(UI.ease).start()
                            true
                        }
                        else -> true
                    }
                }
            }
        }
        val available = android.graphics.Rect().also { root.getWindowVisibleDisplayFrame(it) }
        val dockSpace = if (!anchored && screen == "web" && !immersive && !chromeHidden &&
            !editingPage() && available.height() > chrome.height + dp(240)) chrome.height else 0
        val maxHeight = ((available.height().takeIf { it > 0 } ?: root.height) - dockSpace).let { (it * .74f).toInt().coerceAtLeast(dp(128)) }
        val scroll = object : ScrollView(this) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                val limit = maxHeight - dp(if (anchored) 34 else 64)
                val height = View.MeasureSpec.getSize(heightSpec)
                val cap = if (View.MeasureSpec.getMode(heightSpec) == View.MeasureSpec.UNSPECIFIED) limit else minOf(limit, height)
                super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(cap.coerceAtLeast(1), View.MeasureSpec.AT_MOST))
            }
        }.apply { addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        panel.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, if (anchored) 0f else 1f))
        val holder = FrameLayout(this).apply {
            setPadding(if (anchored) 0 else dp(12), 0, if (anchored) 0 else dp(12), if (anchored) 0 else dp(8))
            addView(surface, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        dialog.setContentView(holder)
        val width = minOf(root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels,
            dp(if (anchored) 286 else 560))
        holder.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST))
        val anchorPosition = IntArray(2)
        if (anchored) anchor!!.getLocationOnScreen(anchorPosition)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setWindowAnimations(0)
            setGravity(if (anchored) Gravity.TOP or Gravity.LEFT else Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            if (!anchored) {
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                attributes = attributes.apply { y = dockSpace }
            }
            if (privateMode || this@MainActivity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setDimAmount(if (anchored) 0f else .24f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            if (anchored) {
                val below = anchorPosition[1] + anchor!!.height + dp(6)
                val above = anchorPosition[1] - holder.measuredHeight - dp(6)
                val maxY = (available.bottom - holder.measuredHeight - dp(8)).coerceAtLeast(available.top)
                val maxX = (available.right - width - dp(8)).coerceAtLeast(available.left)
                val desired = if (below <= maxY) below else above
                attributes = attributes.apply {
                    x = (anchorPosition[0] + anchor.width - width).coerceIn(available.left, maxX) - available.left
                    y = desired.coerceIn(available.top, maxY) - available.top
                }
            }
        }
        dialog.setOnDismissListener {
            surface.animate().cancel()
            if (sheet == dialog) sheet = null
            menuAnchor = null
            onDismiss()
        }
        dialog.setOnKeyListener { _, key, event ->
            if (key == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP &&
                ViewCompat.getRootWindowInsets(holder)?.isVisible(WindowInsetsCompat.Type.ime()) != true) {
                dismissWithMotion()
                true
            } else false
        }
        dialog.show()
        dialog.window?.setLayout(width, WRAP_CONTENT)
        dialog.setCanceledOnTouchOutside(true)
        surface.doOnPreDraw {
            backdrop.prepare()
            if (animate() && !exiting) {
                surface.alpha = .25f
                if (anchored) {
                    surface.pivotX = (anchorPosition[0] - available.left).toFloat().coerceIn(0f, surface.width.toFloat())
                    surface.pivotY = if (anchorPosition[1] < available.centerY()) 0f else surface.height.toFloat()
                    surface.scaleX = .97f
                    surface.scaleY = .97f
                } else surface.translationY = dp(24).toFloat()
                surface.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                    .setDuration(if (anchored) UI.control else UI.sheet).setInterpolator(UI.ease).start()
            }
        }
    }

    internal fun anchorMenu(view: View) { menuAnchor = view }

    internal fun contextActions(title: String, actions: List<MenuAction>) {
        val box = line(true)
        val anchor = menuAnchor
        menuAnchor = null
        val ordered = actions.sortedWith(compareBy<MenuAction> { it.danger }.thenBy { it.group })
        ordered.forEachIndexed { index, action ->
            val previous = ordered.getOrNull(index - 1)
            if (previous != null && (action.danger != previous.danger || action.group != previous.group)) {
                box.addView(View(this).apply { setBackgroundColor(colors.line) },
                    LinearLayout.LayoutParams(MATCH_PARENT, maxOf(1, dp(1))).apply { setMargins(dp(10), dp(4), dp(10), dp(4)) })
            }
            val ink = if (action.danger) (if (dark()) 0xffff8f99.toInt() else 0xffa72d3b.toInt()) else colors.ink
            val item = line().apply {
                minimumHeight = dp(48)
                setPaddingRelative(dp(9), dp(4), dp(12), dp(4))
                background = interactive(Color.TRANSPARENT, dp(9).toFloat(), ink)
                setOnClickListener { sheet?.dismiss(); action.run() }
            }
            item.addView(Symbol(this, action.glyph, ink, opticalSize = 20),
                LinearLayout.LayoutParams(dp(28), dp(36)).apply { marginEnd = dp(9) })
            item.addView(label(action.title, 15f, ink), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            box.addView(item)
        }
        showSheet(title, box, anchor = anchor)
    }

    internal fun options(title: String, options: List<Pair<String, () -> Unit>>) {
        contextActions(title, options.map { (label, run) -> MenuAction(label, "chevron", run = run) })
    }

    internal fun choices(title: String, values: List<Pair<String, String>>, selected: String,
        badge: ((String) -> View)? = { Symbol(this, "circle", colors.muted) }, choose: (String) -> Unit) {
        val body = line(true)
        values.forEach { (key, name) ->
            val current = key == selected
            val option = line().apply {
                minimumHeight = dp(49)
                setPaddingRelative(dp(4), dp(3), dp(8), dp(3))
                background = interactive(if (current) colors.selected else Color.TRANSPARENT, dp(12).toFloat(), colors.ink)
                isSelected = current
                setOnClickListener { sheet?.dismiss(); choose(key) }
            }
            if (badge != null) option.addView(badge(key), LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(7) })
            option.addView(label(name, 15f, bold = current), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (current) option.addView(Symbol(this, "check", colors.accent), LinearLayout.LayoutParams(dp(30), dp(30)))
            body.addView(option)
            spacer(body, 2)
        }
        showSheet(title, body)
    }

    internal fun informationSection(parent: LinearLayout, title: String, detail: String) {
        addText(parent, title, 15f, bold = true)
        spacer(parent, 6)
        addText(parent, detail, 15f, muted = true).setLineSpacing(dp(4).toFloat(), 1f)
    }

    internal fun confirm(
        title: String, detail: String, cancel: () -> Unit = {}, danger: Boolean = true, yes: () -> Unit
    ) {
        var allowed = false
        val box = line(true)
        box.setPaddingRelative(dp(5), dp(6), dp(5), dp(2))
        if (detail.isNotEmpty()) {
            addText(box, detail.take(4096), 15f, muted = true).setLineSpacing(dp(3).toFloat(), 1f)
            spacer(box, 20)
        }
        box.addView(button(b("Confirm", "Подтвердить"), true) { allowed = true; sheet?.dismiss(); yes() }.apply {
            if (!danger) return@apply
            val tint = if (dark()) 0xffff9aa7.toInt() else 0xffa63041.toInt()
            val fill = if (dark()) 0xff39252a.toInt() else 0xfff9e8eb.toInt()
            setTextColor(tint)
            background = interactive(fill, dp(14).toFloat(), tint)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        spacer(box, 8)
        box.addView(button(b("Cancel", "Отмена")) { sheet?.dismiss() }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        showSheet(title, box) { if (!allowed) cancel() }
    }

    internal fun input(title: String, hint: String, initial: String, secret: Boolean = false, cancel: () -> Unit = {}, go: Boolean = false, submit: (String) -> Unit) {
        val box = line(true)
        val field = field(hint, initial, secret)
        if (go) field.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        box.addView(field, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        spacer(box, 12)
        var accepted = false
        fun accept() {
            if (accepted) return
            accepted = true
            val value = field.text.toString()
            if (secret) field.text.clear()
            sheet?.dismiss()
            submit(value)
        }
        box.addView(button(if (go) b("Go", "Перейти") else b("Continue", "Продолжить"), true, ::accept), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        field.setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_GO || (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP)) { accept(); true } else false
        }
        showSheet(title, box) { if (!accepted) cancel() }
        if (go) {
            field.requestFocus()
            field.selectAll()
            sheet?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    private var noticeView: View? = null
    private var dismissNotice: Runnable? = null
    private val clearNotice = Runnable {
        dismissNotice?.let { noticeView?.removeCallbacks(it) }
        dismissNotice=null
        noticeView?.animate()?.cancel()
        (noticeView?.parent as? FrameLayout)?.removeView(noticeView)
        noticeView = null
    }

    internal fun notice(message: String, actionTitle: String? = null, action: (() -> Unit)? = null) {
        if (!::root.isInitialized || isDestroyed || isInPictureInPictureMode) return
        if (action==null && noticeView?.isAttachedToWindow==true && noticeView?.tag==message) return
        clearNotice.run()
        val banner = line().apply {
            setPaddingRelative(dp(14), dp(10), dp(if (action == null) 14 else 8), dp(10))
            background = material(colors.raised, dp(16).toFloat(), colors.line)
            elevation = dp(2).toFloat()
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        banner.addView(label(message, 14f).apply {
            maxWidth = dp(if (action == null) 330 else 220)
            setLineSpacing(dp(2).toFloat(), 1f)
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, 1f))
        if (actionTitle != null && action != null) banner.addView(button(actionTitle) {
            clearNotice.run()
            action()
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        val surface = (sheet?.takeIf { it.isShowing }?.window?.decorView as? FrameLayout) ?: root
        surface.addView(banner, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            marginStart = dp(16)
            marginEnd = dp(16)
            bottomMargin = dp(16 + if (surface === root && !immersive && (screen in primaryScreens || screen == "web")) UI.navigation + 12 else 0)
        })
        noticeView = banner
        if (animate()) {
            banner.alpha = 0f
            banner.translationY = dp(6).toFloat()
            banner.animate().alpha(1f).translationY(0f).setDuration(150).setInterpolator(UI.ease).start()
        }
        val timeout = getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            .getRecommendedTimeoutMillis(if (action == null) 2600 else 6400, if (action == null) 2 else 6)
        if (action==null) banner.tag=message
        val dismiss=Runnable {
            if (noticeView === banner) {
                if (animate()) banner.animate().alpha(0f).setDuration(140).withEndAction {
                    if (noticeView === banner) clearNotice.run()
                }.start() else clearNotice.run()
            }
        }
        dismissNotice=dismiss
        banner.postDelayed(dismiss, timeout.toLong())
    }

}
