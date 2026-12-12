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
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal const val SECURITY_ERROR = 1
internal const val SAFE_BROWSING_ERROR = 2
internal const val PAGE_ERROR = 3

internal class Page(val id: String, val private: Boolean, var session: WebView) {
    var back = false
    var forward = false
    var progress = 100
    var failure = 0
    var fullScreen = false
    var committedUrl: String? = null
    var lastRecorded = ""
    var desktop = false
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

    fun select(item: Entry, private: Boolean): Boolean {
        if (visible?.id == item.id) return true
        val existing = live[item.id]
        val page = existing ?: runCatching { create(item.id, private) }.getOrNull() ?: return false
        hide()
        live[item.id] = page
        visible = page
        if (!page.crashed && foreground) page.session.onResume()
        if (existing == null) {
            val restored = states.remove(item.id)?.let { page.session.restoreState(it) } != null
            if (!restored && item.url.isNotEmpty()) page.session.loadUrl(item.url)
        }
        trim(liveLimit)
        return true
    }

    fun hide() {
        val page = visible ?: return
        exitFullScreen(page)
        cancelUpload(page)
        visible = null
        if (!page.crashed) page.session.onPause()
    }

    fun setForeground(active: Boolean) {
        if (foreground == active) return
        foreground = active
        visible?.takeUnless { it.crashed }?.session?.let { session ->
            if (active) session.onResume() else session.onPause()
        }
        if (!active) trim(1)
    }

    fun trim(keep: Int) {
        while (live.size > keep) {
            val page = live.values.firstOrNull { it != visible } ?: return
            if (!page.crashed && !page.private) {
                val state = Bundle()
                if (page.session.saveState(state) != null && stateSize(state) in 1..262_144) {
                    states[page.id] = state
                    while (states.size > 8) states.remove(states.keys.first())
                }
            }
            closeView(page)
        }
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
        states.remove(id)
    }

    private fun closeView(page: Page) {
        cancelUpload(page)
        live.remove(page.id)
        if (!page.crashed) destroy(page.session)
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

    private fun cookies(page: Page): CookieManager =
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
        val view = WebView(host)
        try {
            if (private) {
                val name = privateName ?: (privatePrefix + UUID.randomUUID()).also { privateName = it }
                WebViewCompat.setProfile(view, name)
            }
            val page = Page(id, private, view)
            view.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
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
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (Address.web(request.url.toString()) != null || request.url.toString() == "about:blank") return false
            if (visible == page && request.isForMainFrame && request.hasGesture() && !request.isRedirect &&
                request.url.scheme in setOf("mailto", "tel", "geo", "sms")) host.external(request.url)
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            page.committedUrl = null
            page.failure = 0
            page.progress = 1
            sync(page, url)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            sync(page, url)
            if (!page.private && !isReload && page.progress == 100 && page.failure == 0 && Address.web(url) != null) host.record(page)
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            if (view.url == url && !page.crashed) page.committedUrl = url
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (page.crashed || view.url != url) return
            page.progress = 100
            sync(page, url)
            if (page.failure == 0 && Address.web(url) != null) {
                host.title(page, view.title.orEmpty())
                if (!page.private) {
                    host.record(page)
                    flushCookies()
                }
            }
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) fail(page, PAGE_ERROR)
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
                if (visible == page && !page.crashed) handler.proceed(user.text.toString(), password)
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

        override fun onReceivedTitle(view: WebView, title: String?) = host.title(page, title.orEmpty())

        override fun onReceivedIcon(view: WebView, icon: Bitmap) {
            val url = page.committedUrl ?: return
            if (!page.private && !page.crashed && view.url == url && host.tab(page.id)?.url == Address.web(url))
                host.siteIcon(url, icon)
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (visible != page || !isUserGesture || host.setting("popups", "false") != "true") return false
            val item = host.popup(page.private) ?: return false
            val child = runCatching { create(item.id, page.private) }.getOrElse {
                host.discardPopup(item, page.private)
                return false
            }
            live[item.id] = child
            trim(liveLimit)
            (resultMsg.obj as WebView.WebViewTransport).webView = child.session
            resultMsg.sendToTarget()
            view.post { if (live[item.id] === child && visible == page) host.openTab(item.id) }
            return true
        }

        override fun onCloseWindow(window: WebView) = host.closeTab(page.id)

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            if (visible != page || params.mode !in setOf(FileChooserParams.MODE_OPEN, FileChooserParams.MODE_OPEN_MULTIPLE)) {
                callback.onReceiveValue(null)
                return true
            }
            upload?.second?.onReceiveValue(null)
            val pending = page to callback
            upload = pending
            val types = params.acceptTypes.map { it.trim() }.filter { '/' in it }.distinct()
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
                callback.onReceiveValue(if (visible == page && !page.crashed && allowed) files.toTypedArray() else null)
            }
            return true
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            val mapping = mapOf(
                PermissionRequest.RESOURCE_VIDEO_CAPTURE to Manifest.permission.CAMERA,
                PermissionRequest.RESOURCE_AUDIO_CAPTURE to Manifest.permission.RECORD_AUDIO
            )
            val androidPermissions = request.resources.mapNotNull(mapping::get)
            if (!sameSecureOrigin(page, request.origin.toString()) || androidPermissions.size != request.resources.size) {
                request.deny()
                return
            }
            host.sitePermission(request.origin.toString(), host.b("Camera and microphone access", "Доступ к камере и микрофону")) { allowed ->
                if (!allowed || !sameSecureOrigin(page, request.origin.toString())) request.deny()
                else host.androidPermissions(androidPermissions) {
                    if (it && sameSecureOrigin(page, request.origin.toString())) request.grant(request.resources) else request.deny()
                }
            }
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
            if (!sameSecureOrigin(page, origin)) { callback.invoke(origin, false, false); return }
            host.sitePermission(origin, host.b("Location", "Местоположение")) { allowed ->
                if (!allowed || !sameSecureOrigin(page, origin)) callback.invoke(origin, false, false)
                else host.androidPermissions(listOf(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                    callback.invoke(origin, it && sameSecureOrigin(page, origin), false)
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

    fun switchDesktop(page: Page) {
        if (page.crashed) return
        page.desktop = !page.desktop
        val settings = page.session.settings
        // Reset to the provider's current UA on return to mobile mode.
        settings.userAgentString = if (page.desktop) {
            WebSettings.getDefaultUserAgent(host).replace(" Mobile ", " ")
        } else null
    }
}

