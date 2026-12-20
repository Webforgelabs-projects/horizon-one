package app.horizon.one

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.os.Parcel
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal const val SECURITY_ERROR = 1
internal const val SAFE_BROWSING_ERROR = 2
internal const val PAGE_ERROR = 3
internal const val TIMEOUT_ERROR = 4

internal fun desktopAgent(provider: String): String {
    val version = Regex("""(?:Chrome|Chromium)/[0-9.]+""").find(provider)?.value
    return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
        listOfNotNull(version, "Safari/537.36").joinToString(" ")
}

internal class Page(val id: String, val private: Boolean, var session: WebView) {
    data class Source(val url: String, val site: String)
    @Volatile var source = Source("", "")
    val sourceUrl get() = source.url
    val site get() = source.site
    val videos = VideoSources()
    var viewportScript: androidx.webkit.ScriptHandler? = null
    @Volatile var pausedSite: String? = null
    var inactiveSince = 0L
    var protected = false
    var restoreScroll = 0
    var back = false
    var forward = false
    var progress = 100
    var documentId = 0L
    var styleGeneration = 0L
    var styledDocument = -1L
    var pendingStyles: Any? = null
    var failure = 0
    var fullScreen = false
    var committedUrl: String? = null
    var lastRecorded = ""
    var desktop = false
    var mobileHints: UserAgentMetadata? = null
    var crashed = false
    var custom: View? = null
    var customCallback: WebChromeClient.CustomViewCallback? = null
    val secure get() = !crashed && failure == 0 && session.url?.startsWith("https://") == true
}

internal class Browser(private val host: MainActivity) {
    companion object {
        private const val privatePrefix = "horizon-private-"
        private var swept = false
        private const val liveLimit = 2
        private val cookieWriter = Executors.newSingleThreadExecutor()
        private val flushPending = AtomicBoolean()
    }

    private val live = LinkedHashMap<String, Page>(8, .75f, true)
    private val states = linkedMapOf<String, Bundle>()
    private var privateName: String? = null
    private var normalInitialized = false
    private var foreground = true
    private var upload: Pair<Page, ValueCallback<Array<Uri>>>? = null
    var visible: Page? = null
        private set

    @Volatile var blocking = Blocking(false, false, false, emptySet())
        private set
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val sleep = Runnable { scheduleSleep() }
    private val positions = mutableMapOf<String, Int>()

    fun configure() {
        Filters.start(host.applicationContext)
        val previous = blocking
        blocking = Blocking(host.setting("blockAds", "true") == "true",
            host.setting("blockTrackers", "false") == "true",
            host.setting("hideBanners", "false") == "true",
            host.setting("filterExceptions", "").split(' ').mapNotNull(::siteName).toSet())
        if (blocking != previous) for (page in live.values.toList()) {
            if (page.crashed || page.site.isBlank()) continue
            page.pendingStyles = null
            page.styleGeneration++
            page.styledDocument = -1L
            page.session.evaluateJavascript(
                "(() => {const stop = window[Symbol.for('horizon.observer')]; if (typeof stop === 'function') stop()})()", null)
            if (page.failure == 0) blocking.applyCosmetics(page, page.site)
        }
        scheduleSleep()
    }

    private fun scheduleSleep() {
        handler.removeCallbacks(sleep)
        val mode = host.setting("sleepTabs", "auto")
        if (mode == "never") return
        val delay = (mode.toLongOrNull() ?: 5L) * 60_000L
        val now = android.os.SystemClock.elapsedRealtime()
        var next = Long.MAX_VALUE
        for (page in live.values.toList()) {
            if (page === visible || page.inactiveSince == 0L || page.protected || page.crashed ||
                page.fullScreen || page.id in host.saving || upload?.first === page || page.progress < 100) continue
            val remaining = page.inactiveSince + delay - now
            if (remaining <= 0) unload(page) else next = minOf(next, remaining)
        }
        if (next != Long.MAX_VALUE) handler.postDelayed(sleep, next)
    }

    fun privateAvailable(): Boolean = runCatching {
        val supported = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)
        if (supported) cleanAbandonedProfiles()
        supported
    }.getOrDefault(false)

    fun cleanAbandonedProfiles() {
        if (swept || !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
        val store = ProfileStore.getInstance()
        store.getAllProfileNames().filter { it.startsWith(privatePrefix) && it != privateName }.forEach {
            runCatching { store.deleteProfile(it) }
        }
        swept = true
    }

    fun completeClearAvailable(): Boolean = runCatching {
        WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)
    }.getOrDefault(false)

    fun view(): WebView = checkNotNull(visible).session
    fun get(id: String) = live[id]

    fun replaceSleepingTarget(id: String) {
        positions.remove(id)
        states.remove(id)
    }

    fun select(item: Entry, private: Boolean): Boolean {
        if (host.privates.any { it.id == item.id } != private) return false
        if (visible?.id == item.id) return visible?.private == private
        val existing = live[item.id]
        val page = existing ?: runCatching { create(item.id, private) }.getOrNull() ?: return false
        hide()
        live[item.id] = page
        visible = page
        page.inactiveSince = 0
        if (!page.crashed && foreground) page.session.onResume()
        if (existing == null) {
            if (item.extra == "desktop") applyLayout(page, true)
            page.restoreScroll = positions.remove(item.id) ?: 0
            val restored = states.remove(item.id)?.let { saved ->
                runCatching { page.session.restoreState(saved)?.currentItem != null }.getOrDefault(false)
            } == true
            if (!restored && item.url.isNotEmpty()) page.session.loadUrl(item.url)
        }
        trim(liveLimit)
        scheduleSleep()
        return true
    }

    fun hide() {
        val page = visible ?: return
        exitFullScreen(page)
        cancelUpload(page)
        visible = null
        page.inactiveSince = android.os.SystemClock.elapsedRealtime()
        if (!page.crashed) {
            page.protected = true
            val stamp = page.inactiveSince
            page.session.evaluateJavascript("""
                (() => !!document.querySelector('[contenteditable]:not([contenteditable=false]),[role=textbox],input[type=file]') ||
                  Array.from(document.querySelectorAll('input,textarea,select')).some(e =>
                    e.type !== 'hidden' && (e.tagName === 'SELECT' ? Array.from(e.options).some(o => o.selected !== o.defaultSelected) :
                    e.value !== e.defaultValue || e.checked !== e.defaultChecked)) ||
                  Array.from(document.querySelectorAll('audio,video')).some(e => !e.paused && !e.ended))()
            """.trimIndent()) { result ->
                if (page.inactiveSince == stamp && live.values.contains(page) && page!==visible) {
                    page.protected = result != "false"
                    if(!page.private) host.age.protect(page.id,page.protected)
                    scheduleSleep()
                }
            }
            page.session.onPause()
        }
    }

    fun setForeground(active: Boolean) {
        if (foreground == active) return
        foreground = active
        visible?.takeUnless { it.crashed }?.session?.let { session ->
            if (active) session.onResume() else session.onPause()
        }
        if (active) scheduleSleep() else if (host.setting("sleepTabs", "auto") == "auto" && visible != null) trim(1)
    }

    fun canExpire(id:String) = !live.containsKey(id)
    fun recheck(page:Page) {
        if(page.crashed || page === visible) return
        val stamp=page.inactiveSince
        page.session.evaluateJavascript("!!document.querySelector('input,textarea,select,[contenteditable]:not([contenteditable=false]),[role=textbox]')") {
            if(page.inactiveSince==stamp && live[page.id]===page && page!==visible) {
                page.protected=it!="false"
                if(!page.private) host.age.protect(page.id,page.protected)
                scheduleSleep()
            }
        }
    }

    fun trim(keep: Int) {
        while (live.size > keep) {
            val page = live.values.firstOrNull { it != visible && it.id !in host.saving && upload?.first !== it } ?: return
            unload(page)
        }
    }

    private fun unload(page: Page) {
        if (!page.private) host.age.protect(page.id,page.protected)
        if (!page.crashed) {
            positions[page.id] = page.session.scrollY
            if (!page.private) {
                val state = Bundle()
                runCatching {
                    if (page.session.saveState(state) != null && stateSize(state) in 1..262_144) {
                        states[page.id] = state
                        while (states.size > 8) states.remove(states.keys.first())
                    }
                }
            }
        }
        closeView(page)
    }

    private fun stateSize(state: Bundle): Int {
        val parcel = Parcel.obtain()
        return try {
            state.writeToParcel(parcel, 0)
            parcel.dataSize()
        } finally {
            parcel.recycle()
        }
    }

    fun close(id: String) {
        val page = live[id]
        if (page != null) {
            if (visible == page) hide()
            closeView(page)
        }
        positions.remove(id)
        states.remove(id)
    }

    private fun closeView(page: Page) {
        cancelUpload(page)
        page.pendingStyles = null
        live.remove(page.id)
        if (!page.crashed) {
            page.viewportScript?.remove()
            page.viewportScript = null
            page.session.webChromeClient = null
            page.session.webViewClient = WebViewClient()
            destroy(page.session)
        }
    }

    private fun destroy(view: WebView) {
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }

    fun endPrivateSession() {
        val name = privateName ?: return
        privateName = null
        runCatching {
            val store = ProfileStore.getInstance()
            val profile = store.getProfile(name) ?: return@runCatching
            profile.geolocationPermissions.clearAll()
            profile.cookieManager.removeAllCookies(null)
            WebStorageCompat.deleteBrowsingData(profile.webStorage) {
                // Loaded profiles may only be removable from a fresh process.
                runCatching { store.deleteProfile(name) }
            }
        }
    }

    fun dispose() {
        hide()
        live.values.toList().forEach(::closeView)
        handler.removeCallbacks(sleep)
        positions.clear()
        states.clear()
        endPrivateSession()
    }

    fun flushCookies() {
        if (!normalInitialized || !flushPending.compareAndSet(false, true)) return
        cookieWriter.execute {
            try {
                runCatching { CookieManager.getInstance().flush() }
            } finally {
                flushPending.set(false)
            }
        }
    }

    fun applyCookiePolicy(policy: String) {
        runCatching { CookieManager.getInstance().setAcceptCookie(policy != "block") }
        live.values.filterNot(Page::crashed).forEach { applyCookies(it, policy) }
    }

    private fun applyCookies(page: Page, policy: String) {
        val jar = cookies(page)
        jar.setAcceptCookie(policy != "block")
        jar.setAcceptThirdPartyCookies(page.session, false)
    }

    fun cookies(page: Page): CookieManager =
        if (page.private) WebViewCompat.getProfile(page.session).cookieManager else CookieManager.getInstance()

    fun clearSiteData(done: () -> Unit) {
        live.values.filterNot(Page::private).map(Page::id).forEach(::close)
        states.keys.removeAll { id -> host.privates.none { it.id == id } }
        GeolocationPermissions.getInstance().clearAll()
        android.webkit.WebViewDatabase.getInstance(host).clearHttpAuthUsernamePassword()
        WebStorageCompat.deleteBrowsingData(WebStorage.getInstance(), done)
    }

    fun clearCache(): Boolean = runCatching {
        val existing = live.values.firstOrNull { !it.private && !it.crashed }?.session
        if (existing != null) existing.clearCache(true)
        else WebView(host).let { try { it.clearCache(true) } finally { destroy(it) } }
        true
    }.getOrDefault(false)

    private fun create(id: String, private: Boolean): Page {
        val supportsPrivate = privateAvailable()
        check(!private || supportsPrivate)
        WebView.setWebContentsDebuggingEnabled(false)
        val view = PullWebView(host)
        try {
            if (private) {
                val name = privateName ?: (privatePrefix + UUID.randomUUID()).also { privateName = it }
                WebViewCompat.setProfile(view, name)
            }
            val page = Page(id, private, view)
            view.canRefresh = { visible === page && !page.fullScreen && !page.crashed && page.failure == 0 && page.progress == 100 }
            view.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                @Suppress("DEPRECATION")
                run {
                    allowFileAccessFromFileURLs = false
                    allowUniversalAccessFromFileURLs = false
                }
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                safeBrowsingEnabled = true
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(true)
                setSupportZoom(true)
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = true
                displayZoomControls = false
                mediaPlaybackRequiresUserGesture = true
                if (private) cacheMode = WebSettings.LOAD_NO_CACHE
            }
            if (private) {
                view.isSaveEnabled = false
                view.isSaveFromParentEnabled = false
                view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                view.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
            }
            applyCookies(page, host.setting("cookies", "firstParty"))
            if (!private) normalInitialized = true
            view.webViewClient = navigation(page)
            view.webChromeClient = chrome(page)
            view.setDownloadListener { url, agent, disposition, mime, _ ->
                if (visible == page) {
                    val address = Address.web(url)?.takeIf { it.startsWith("https://") }
                    if (address == null) host.notice(host.b("This type of download is unavailable in WebView", "WebView не поддерживает этот тип загрузки"))
                    else host.downloads.accept(address, agent, disposition, mime, page.private) {
                        val current = if (!page.crashed && visible == page) page.session.url else null
                        if (current != null && mayForwardCookies(current, address, host.setting("cookies", "firstParty"))) {
                            cookies(page).getCookie(address)
                        } else null
                    }
                }
            }
            view.setOnLongClickListener {
                val hit = view.hitTestResult
                val link = when (hit.type) {
                    WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.IMAGE_TYPE -> hit.extra?.let(Address::web)
                    else -> null
                }
                if (link != null && visible == page) host.linkMenu(link)
                link != null && visible == page
            }
            var scrollRun = 0
            view.setOnScrollChangeListener { _, _, y, _, old ->
                if (visible == page) {
                    // Focus, scroll anchoring and IME resize also produce scroll callbacks.
                    if (!view.recentDrag || host.editingPage()) {
                        scrollRun = 0
                        return@setOnScrollChangeListener
                    }
                    val delta = y - old
                    if ((scrollRun > 0 && delta < 0) || (scrollRun < 0 && delta > 0)) scrollRun = 0
                    scrollRun += delta
                    if (y <= host.dp(32) || kotlin.math.abs(scrollRun) >= host.dp(42)) {
                        host.scrollChrome(y <= host.dp(32) || scrollRun < 0)
                        scrollRun = 0
                    }
                }
            }
            return page
        } catch (failure: Exception) {
            destroy(view)
            throw failure
        }
    }

    private fun sync(page: Page, url: String?) {
        if (page.crashed) return
        url?.let(Address::web)?.let { host.location(page, it) }
        page.back = page.session.canGoBack()
        page.forward = page.session.canGoForward()
        host.pageChanged(page)
    }

    private fun fail(page: Page, code: Int) {
        exitFullScreen(page)
        page.failure = code
        page.progress = 100
        host.pageChanged(page)
    }

    private fun navigation(page: Page) = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? {
            if (request.isForMainFrame || request.url.scheme !in listOf("https", "http")) return null
            val config = blocking
            val source = page.source
            if ((!config.ads && !config.trackers) || !config.active(source.site, page.pausedSite) || !config.blocks(source.url, request)) {
                page.videos.observe(request)
                return null
            }
            if (!page.private) Protection.blocked(host.applicationContext)
            return android.webkit.WebResourceResponse("text/plain", "UTF-8", 403, "Blocked",
                mapOf("Cache-Control" to "no-store"), java.io.ByteArrayInputStream(ByteArray(0)))
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (Address.web(request.url.toString()) != null || request.url.toString() == "about:blank") return false
            if (visible == page && request.isForMainFrame && request.hasGesture() && !request.isRedirect &&
                request.url.scheme in setOf("mailto", "tel", "geo", "sms")) host.external(request.url)
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (page.crashed) return
            cancelUpload(page)
            val address = Address.web(url).orEmpty()
            page.source = Page.Source(address, Uri.parse(address).host?.lowercase()?.trimEnd('.').orEmpty())
            if (page.pausedSite != page.site) page.pausedSite = null
            page.committedUrl = null
            page.pendingStyles = null
            page.videos.reset()
            page.documentId++
            page.failure = 0
            page.progress = 1
            sync(page, url)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (view.url == url && url != page.sourceUrl && origin(url) == origin(page.sourceUrl)) page.source = page.source.copy(url = url)
            sync(page, url)
            if (!page.private && !isReload && page.progress == 100 && page.failure == 0 && Address.web(url) != null) host.record(page)
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            if (view.url != url || page.crashed) return
            page.committedUrl = url
            if (page.desktop && page.viewportScript == null && page.failure == 0)
                view.evaluateJavascript(DESKTOP_VIEWPORT, null)
            if (page.failure == 0 && Address.web(url) != null) blocking.applyCosmetics(page, page.site)
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (page.crashed || view.url != url) return
            page.progress = 100
            sync(page, url)
            if (page.failure == 0 && Address.web(url) != null) {
                blocking.applyCosmetics(page, page.site)
                if (page.restoreScroll > 0) {
                    view.scrollTo(0, page.restoreScroll)
                    page.restoreScroll = 0
                }
                if (page !== visible) handler.post(sleep)
                host.title(page, view.title.orEmpty())
                if (!page.private) {
                    host.record(page)
                    flushCookies()
                }
            }
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame || page.crashed || page.session !== view) return
            val failed = request.url.toString()
            if (page.sourceUrl.isNotEmpty() && failed != page.sourceUrl && failed != view.url) return
            if (page.failure == 0) fail(page, if (error.errorCode == WebViewClient.ERROR_TIMEOUT) TIMEOUT_ERROR else PAGE_ERROR)
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            if (origin(error.url) == view.url?.let(::origin)) fail(page, SECURITY_ERROR)
        }

        override fun onSafeBrowsingHit(view: WebView, request: WebResourceRequest, threatType: Int, response: SafeBrowsingResponse) {
            response.backToSafety(false)
            if (request.isForMainFrame) fail(page, SAFE_BROWSING_ERROR)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (page.session == view && !page.crashed) {
                page.pendingStyles = null
                page.crashed = true
                page.failure = PAGE_ERROR
                page.back = false
                page.forward = false
                cancelUpload(page)
                destroy(view)
                fail(page, PAGE_ERROR)
            }
            return true
        }

        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, domain: String, realm: String) {
            val address = view.url?.let(Address::web)?.let(Uri::parse)
            if (page.private || visible != page || address?.scheme != "https" || !domain.equals(address.host, true)) {
                handler.cancel()
                return
            }
            val form = host.line(true)
            val document = page.documentId
            val challengeOrigin = origin(address.toString())
            val user = host.field(host.b("Username", "Имя пользователя"))
            val secret = host.field(host.b("Password", "Пароль"), secret = true)
            form.addView(user)
            host.spacer(form, 9)
            form.addView(secret)
            host.spacer(form, 12)
            var answered = false
            form.addView(host.button(host.b("Sign in", "Войти"), true) {
                answered = true
                val password = secret.text.toString()
                secret.text.clear()
                if (page.documentId == document && challengeOrigin != null && sameSecureOrigin(page, challengeOrigin)) handler.proceed(user.text.toString(), password)
                else handler.cancel()
                host.sheet?.dismiss()
            })
            host.showSheet(host.b("Site authentication", "Авторизация на сайте"), form) {
                if (!answered) handler.cancel()
            }
        }
    }

    private fun chrome(page: Page) = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, progress: Int) {
            if (page.failure == 0) page.progress = progress
            host.pageChanged(page)
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            if (!page.crashed) host.title(page, title.orEmpty())
        }

        override fun onReceivedIcon(view: WebView, icon: Bitmap) {
            val url = page.committedUrl ?: return
            if (!page.private && !page.crashed && view.url == url && host.tab(page.id)?.url == Address.web(url))
                host.siteIcon(url, icon)
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (visible !== page || page.crashed || !isUserGesture || page.private != host.privateMode) return false
            if (host.setting("popups", "false") != "true" && isDialog) return false
            val item = host.popup(page.private) ?: return false
            val child = runCatching { create(item.id, page.private) }.getOrElse {
                host.discardPopup(item, page.private)
                return false
            }
            live[item.id] = child
            trim(liveLimit)
            (resultMsg.obj as WebView.WebViewTransport).webView = child.session
            resultMsg.sendToTarget()
            view.post { if (live[item.id] === child && visible === page && host.privateMode == page.private) host.openTab(item.id) }
            return true
        }

        override fun onCloseWindow(window: WebView) = host.closeTab(page.id)

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            if (visible != page || params.mode !in setOf(FileChooserParams.MODE_OPEN, FileChooserParams.MODE_OPEN_MULTIPLE)) {
                callback.onReceiveValue(null)
                return true
            }
            upload?.second?.onReceiveValue(null)
            val document = page.documentId
            val pending = page to callback
            upload = pending
            val types = params.acceptTypes.take(32).map { it.trim() }
                .filter { it.length <= 128 && it.matches(Regex("[A-Za-z0-9.+*_-]+/[A-Za-z0-9.+*_-]+")) }.distinct()
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(types.singleOrNull() ?: "*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
            if (types.size > 1) intent.putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
            host.pick(intent) { result ->
                if (upload !== pending) return@pick
                upload = null
                val clip = result?.clipData
                val files = if (clip == null) listOfNotNull(result?.data)
                    else if (clip.itemCount <= 32) List(clip.itemCount) { clip.getItemAt(it).uri } else emptyList()
                val allowed = files.isNotEmpty() && files.all {
                    val authority = it.authority
                    it.scheme == "content" && authority != null &&
                        host.packageManager.resolveContentProvider(authority, 0)?.packageName != host.packageName &&
                        !authority.startsWith(host.packageName) &&
                        host.checkUriPermission(it, android.os.Process.myPid(), android.os.Process.myUid(),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
                }
                callback.onReceiveValue(if (visible == page && !page.crashed && page.documentId == document && allowed) files.toTypedArray() else null)
            }
            return true
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            val mapping = mapOf(
                PermissionRequest.RESOURCE_VIDEO_CAPTURE to Manifest.permission.CAMERA,
                PermissionRequest.RESOURCE_AUDIO_CAPTURE to Manifest.permission.RECORD_AUDIO
            )
            val document = page.documentId
            val androidPermissions = request.resources.mapNotNull(mapping::get)
            if (!sameSecureOrigin(page, request.origin.toString()) || androidPermissions.size != request.resources.size) {
                request.deny()
                return
            }
            val label = when (androidPermissions.singleOrNull()) {
                Manifest.permission.CAMERA -> host.b("Camera access", "Доступ к камере")
                Manifest.permission.RECORD_AUDIO -> host.b("Microphone access", "Доступ к микрофону")
                else -> host.b("Camera and microphone access", "Доступ к камере и микрофону")
            }
            host.sitePermission(request.origin.toString(), label) { allowed ->
                if (!allowed || page.documentId != document || !sameSecureOrigin(page, request.origin.toString())) request.deny()
                else host.androidPermissions(androidPermissions) {
                    if (it && page.documentId == document && sameSecureOrigin(page, request.origin.toString())) request.grant(request.resources) else request.deny()
                }
            }
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
            val document = page.documentId
            if (!sameSecureOrigin(page, origin)) { callback.invoke(origin, false, false); return }
            host.sitePermission(origin, host.b("Location", "Местоположение")) { allowed ->
                if (!allowed || page.documentId != document || !sameSecureOrigin(page, origin)) callback.invoke(origin, false, false)
                else host.androidPermissions(listOf(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                    callback.invoke(origin, it && page.documentId == document && sameSecureOrigin(page, origin), false)
                }
            }
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (visible != page || page.fullScreen) { callback.onCustomViewHidden(); return }
            page.custom = view
            page.customCallback = callback
            page.fullScreen = true
            host.fullScreen(page)
        }

        override fun onHideCustomView() = exitFullScreen(page)
    }

    private fun cancelUpload(page: Page) {
        val pending = upload ?: return
        if (pending.first == page) {
            upload = null
            pending.second.onReceiveValue(null)
        }
    }

    private fun sameSecureOrigin(page: Page, url: String): Boolean {
        if (visible != page || page.crashed || page.failure != 0) return false
        val current = page.session.url?.let(::origin) ?: return false
        return current.startsWith("https://") && current == origin(url)
    }

    fun exitFullScreen(page: Page) {
        if (!page.fullScreen) return
        page.fullScreen = false
        (page.custom?.parent as? ViewGroup)?.removeView(page.custom)
        page.custom = null
        val callback = page.customCallback
        page.customCallback = null
        callback?.onCustomViewHidden()
        host.fullScreen(page)
    }

    fun retry(page: Page, url: String) {
        val address = Address.web(url) ?: return
        if (page.crashed) {
            val replacement = runCatching { create(page.id, page.private) }.getOrNull() ?: return
            if (page.desktop) applyLayout(replacement, true)
            live[page.id] = replacement
            visible = replacement
            host.render()
            replacement.session.loadUrl(address)
        } else {
            page.failure = 0
            page.session.loadUrl(address)
            host.pageChanged(page)
        }
    }

    private fun applyLayout(page: Page, desktop: Boolean) {
        val settings = page.session.settings
        page.viewportScript?.remove()
        page.viewportScript = if (desktop && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(page.session, DESKTOP_VIEWPORT, setOf("*")) else null
        settings.userAgentString = if (desktop) desktopAgent(WebSettings.getDefaultUserAgent(host)) else null
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            if (desktop) page.mobileHints = WebSettingsCompat.getUserAgentMetadata(settings)
            page.mobileHints?.let { original ->
                val hints = if (!desktop) original else UserAgentMetadata.Builder(original)
                    .setMobile(false).setPlatform("Linux").setPlatformVersion("")
                    .setModel("").setArchitecture("x86").setBitness(64)
                    .apply {
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA_FORM_FACTORS))
                            setFormFactors(listOf("Desktop"))
                    }.build()
                WebSettingsCompat.setUserAgentMetadata(settings, hints)
            }
        }
        page.desktop = desktop
    }

    fun switchDesktop(page: Page) {
        if (page.crashed || page !== visible || page.id != host.active) return
        val item = host.tab(page.id) ?: return
        if (page.session.progress in 1..99) page.session.stopLoading()
        applyLayout(page, !page.desktop)
        host.put(item.copy(extra = if (page.desktop) "desktop" else ""), page.private)
        if (page.failure != 0) retry(page, item.url)
        else page.session.reload()
    }
}
