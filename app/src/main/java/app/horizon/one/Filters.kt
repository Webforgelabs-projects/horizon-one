package app.horizon.one

import android.content.Context
import android.util.AtomicFile
import java.io.*
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.net.ssl.HttpsURLConnection

internal object NativeRules {
    init { System.loadLibrary("adblock_ffi") }
    external fun compile(text: ByteArray, ads: Boolean): ByteArray?
    external fun install(ads: ByteArray, tracking: ByteArray): Boolean
    external fun blocks(url: String, source: String, kind: String, method: String, mode: Int): Boolean
    external fun selectors(url: String): String?
}

internal class Notices(text: String) {
    private val exceptions = HashMap<String, MutableSet<String>>()
    val selectors: String
    init {
        val simple = Regex("""[.#][A-Za-z_][A-Za-z0-9_-]{2,70}""")
        val selected = sortedSetOf<String>()
        for (line in text.lineSequence()) {
            if (line.length > 4096) continue
            val excluded = "#@#" in line
            if (!excluded && !line.startsWith("##")) continue
            val key = if (excluded) line.substringAfter("#@#") else line.drop(2)
            if (!simple.matches(key)) continue
            val name = key.lowercase()
            if ("cookie" !in name || listOf("banner","bar","alert","notice").none { it in name }) continue
            if (excluded) {
                for (domain in line.substringBefore("#@#").split(',')) {
                    exceptions.getOrPut(domain) { mutableSetOf() }.add(key)
                }
            } else selected.add(key)
        }
        selectors = selected.joinToString(",")
    }

    fun excluded(site: String): String = buildString {
        var domain = site
        while (domain.isNotEmpty()) {
            exceptions[domain]?.forEach { append(it).append(',') }
            domain = domain.substringAfter('.', "")
        }
    }
}

internal enum class FilterUpdate { UPDATED, CURRENT, FAILED }

internal object Filters {
    private var fingerprint: ByteArray? = null
    private val worker = Executors.newSingleThreadExecutor()
    private val started = AtomicBoolean()
    val updating = AtomicBoolean()
    private val ready = CountDownLatch(1)
    @Volatile var rules: Notices? = null
        private set

    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "filters-0.13.7.gz"))

    private fun DataInputStream.part(limit: Int) = ByteArray(readInt().also {
        require(it in 1..limit)
    }).also { readFully(it) }

    private fun activate(ads: ByteArray, tracking: ByteArray, cookies: ByteArray) {
        val notices = Notices(cookies.toString(Charsets.UTF_8))
        require(notices.selectors.length in 10000..400000)
        require(NativeRules.install(ads, tracking))
        rules = notices
    }

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        worker.execute {
            try {
                runCatching {
                    DataInputStream(GZIPInputStream(file(context).openRead()).buffered()).use {
                        val ads = it.part(12000000)
                        val tracking = it.part(12000000)
                        val cookies = it.part(3000000)
                        val hash = when (it.read()) {
                            -1 -> null
                            1 -> ByteArray(32).also { bytes -> it.readFully(bytes); require(it.read() == -1) }
                            else -> error("Unknown filter metadata")
                        }
                        activate(ads, tracking, cookies)
                        fingerprint = hash
                    }
                }.recoverCatching {
                    val assets = context.assets
                    activate(assets.open("easylist.idx").use { it.readBytes() },
                        assets.open("easyprivacy.idx").use { it.readBytes() },
                        GZIPInputStream(assets.open("notices.bin")).use { it.readBytes() })
                    fingerprint = assets.open("lists.sha256").use { it.readBytes() }
                }
                if (rules != null) for (old in listOf("domains.gz", "network-v2.gz"))
                    AtomicFile(File(context.filesDir, old)).delete()
            } finally {
                ready.countDown()
            }
        }
    }

    fun forRequest(): Boolean {
        if (rules == null && started.get()) try {
            ready.await(4, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return rules != null
    }

    private const val MOBILE = "AdGuard Mobile Ads filter"
    private const val LIGHT = "HaGeZi's Multi LIGHT"

    private fun download(list: String): String {
        val address = when (list) {
            MOBILE -> "https://filters.adtidy.org/extension/ublock/filters/11.txt"
            LIGHT -> "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/light.txt"
            "Easylist Cookie List" -> "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt"
            else -> "https://easylist.to/easylist/${list.lowercase()}.txt"
        }
        val connection = URL(address).openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 10000
            connection.readTimeout = 15000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            require(connection.responseCode == 200)
            val deadline = android.os.SystemClock.elapsedRealtime() + 30000
            val text = connection.inputStream.bufferedReader().use { reader ->
                buildString {
                    val block = CharArray(8192)
                    while (true) {
                        val size = reader.read(block)
                        if (size < 0) break
                        require(length + size <= 6_000_000 && android.os.SystemClock.elapsedRealtime() < deadline)
                        append(block, 0, size)
                    }
                }
            }
            return validate(list, text)
        } finally {
            connection.disconnect()
        }
    }

    fun validate(list: String, text: String): String {
        require(text.take(512).contains("! Title: $list", ignoreCase = true))
        val header = text.take(40).let { if (list == MOBILE) it.removePrefix("!") else it }
        require(header.startsWith("[Adblock Plus") && (list == MOBILE || text.endsWith("\n")) && '\u0000' !in text)
        require(text.length >= 400000)
        when (list) {
            MOBILE -> {
                require(text.length < 1200000)
                val normalized = text.replace("\r", "")
                val checksum = normalized.lineSequence().take(10).first { it.startsWith("! Checksum: ") }
                val content = normalized.replaceFirst(checksum + "\n", "").replace(Regex("\n+"), "\n")
                // AdGuard's list checksum detects incomplete downloads. HTTPS authenticates the source.
                val bytes = java.security.MessageDigest.getInstance("MD5").digest(content.toByteArray())
                require(java.util.Base64.getEncoder().withoutPadding().encodeToString(bytes) ==
                    checksum.substringAfter(": ").trim().trimEnd('='))
            }
            LIGHT -> {
                val declared = text.take(4096).substringAfter("! Number of entries: ").substringBefore('\n').trim().toInt()
                require(declared in 60000..120000)
                val domain = Regex("""[|][|][A-Za-z0-9._-]{3,253}\^""")
                val rules = text.lineSequence().filter { domain.matches(it) }.toList()
                require(rules.size == declared)
                return rules.joinToString("\n", postfix = "\n") { it + "\$third-party" }
            }
            else -> require(text.takeLast(16000).contains("@@"))
        }
        require(text.lineSequence().take(160001).count() <= 160000)
        return text
    }

    fun update(context: Context, done: (FilterUpdate) -> Unit) {
        if (!updating.compareAndSet(false, true)) return
        worker.execute {
            val result = runCatching {
                fun input(name: String, ads: Boolean): ByteArray {
                    val extra = download(if (ads) MOBILE else LIGHT)
                    val bytes = (download(name) + extra.trimEnd() + "\n").toByteArray()
                    require(bytes.size <= 6000000)
                    return bytes
                }
                fun index(bytes: ByteArray, ads: Boolean): ByteArray {
                    val data = requireNotNull(NativeRules.compile(bytes, ads))
                    require(data.size in 1500000..12000000)
                    return data
                }
                val adsInput = input("EasyList", true)
                val trackingInput = input("EasyPrivacy", false)
                val cookies = download("Easylist Cookie List").toByteArray()
                require(cookies.size <= 3000000)
                val hash = java.security.MessageDigest.getInstance("SHA-256").run {
                    update(adsInput)
                    update(trackingInput)
                    digest(cookies)
                }
                if (rules != null && hash.contentEquals(fingerprint)) return@runCatching FilterUpdate.CURRENT
                val ads = index(adsInput, true)
                val tracking = index(trackingInput, false)
                val target = file(context)
                val stream = target.startWrite()
                try {
                    val gzip = GZIPOutputStream(stream)
                    val out = DataOutputStream(gzip.buffered())
                    for (data in listOf(ads, tracking, cookies)) {
                        out.writeInt(data.size)
                        out.write(data)
                    }
                    out.writeByte(1)
                    out.write(hash)
                    out.flush()
                    gzip.finish()
                    stream.fd.sync()
                    activate(ads, tracking, cookies)
                    target.finishWrite(stream)
                    fingerprint = hash
                    FilterUpdate.UPDATED
                } catch (e: Throwable) {
                    target.failWrite(stream)
                    throw e
                }
            }
            updating.set(false)
            done(result.getOrDefault(FilterUpdate.FAILED))
        }
    }

    private val styles = Executors.newSingleThreadExecutor()
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    fun prepare(page: Page, url: String, ads: Boolean, show: (String) -> Unit) {
        if (page.pendingStyles != null) return
        val task = Any()
        page.pendingStyles = task
        val document = page.documentId
        val generation = page.styleGeneration
        val view = page.session
        styles.execute {
            val quoted = if (forRequest()) {
                org.json.JSONObject.quote(if (ads) NativeRules.selectors(url).orEmpty() else "")
            } else null
            main.post {
                if (page.pendingStyles !== task) return@post
                page.pendingStyles = null
                if (quoted == null) return@post
                if (!page.crashed && page.styleGeneration == generation && page.documentId == document && page.session === view &&
                    page.styledDocument != document && view.url == url) show(quoted)
            }
        }
    }
}

internal data class Blocking(val ads: Boolean, val trackers: Boolean, val banners: Boolean, val excluded: Set<String>) {
    fun active(site: String, paused: String?) = site.isNotBlank() && site != paused && site !in excluded

    fun blocks(source: String, request: android.webkit.WebResourceRequest): Boolean {
        if ((!ads && !trackers) || !Filters.forRequest()) return false
        val url = request.url.toString()
        if (url.length > 16384 || source.length > 16384) return false
        val headers = request.requestHeaders
        val kind = Resource.type(request.url.encodedPath.orEmpty(),
            headers["Sec-Fetch-Dest"] ?: headers["sec-fetch-dest"], headers["Accept"] ?: headers["accept"])
        val mode = (if (ads) 1 else 0) or (if (trackers) 2 else 0)
        return NativeRules.blocks(url, source, kind, request.method, mode)
    }

    fun applyCosmetics(page: Page, site: String) {
        if ((!ads && !banners) || !active(site, page.pausedSite)) return
        val url = page.session.url ?: return
        val document = page.documentId
        if (page.styledDocument == document) return
        Filters.prepare(page, url, ads) { selectors ->
            val set = Filters.rules ?: return@prepare
            if (!active(site, page.pausedSite)) return@prepare
            installStyles(page, document, site, set, selectors)
        }
    }

    private fun installStyles(page: Page, document: Long, site: String, set: Notices, selectors: String) {
        val generation = page.styleGeneration
        page.session.evaluateJavascript("""
            (() => {
              if (location.hostname.toLowerCase() !== ${org.json.JSONObject.quote(site)} || !document.body) return;
              const id = Symbol.for("horizon.observer");
              if (window[id]) return true;
              const ads = new Set(), complex = [];
              for (const rule of ${selectors}.split('\n')) {
                if (/^[.#][a-zA-Z_][a-zA-Z0-9_-]*$/.test(rule)) ads.add(rule);
                else if (rule && complex.length < 1800 && CSS.supports('selector('+rule+')')) complex.push(rule);
              }
              const notices = new Set('${if (banners) set.selectors else ""}'.split(','));
              for (const selector of '${set.excluded(site)}'.split(',')) notices.delete(selector);
              const marker = 'data-horizon-' + Math.random().toString(36).slice(2);
              const style = document.createElement('style');
              const hidden = new WeakMap();
              if (complex.length) {
                style.textContent = complex.map(s => s+'{display:none!important}').join('\n');
                (document.head || document.documentElement).appendChild(style);
              }
              function restore(e) {
                const original = hidden.get(e);
                if (!original) return;
                if (e.style.display === 'none' && e.style.getPropertyPriority('display') === 'important')
                  e.style.setProperty('display', ...original);
                hidden.delete(e);
                e.removeAttribute(marker);
              }
              const hide = [], reveal = [];
              function applyChanges() {
                for (const e of reveal) restore(e);
                for (const e of hide) {
                  if (!hidden.has(e)) {
                    hidden.set(e, [e.style.display, e.style.getPropertyPriority('display')]);
                    e.setAttribute(marker,'');
                  }
                  e.style.setProperty('display','none','important');
                }
                hide.length = reveal.length = 0;
              }
              const editors = 'input,textarea,[contenteditable]:not([contenteditable=false]),[role=textbox],[role=searchbox]';
              function inspect(e) {
                if (e.matches('body,html,main,article,form,video,audio,button,input,select,textarea,dialog')) return;
                let ad = ads.has('#'+e.id), notice = notices.has('#'+e.id);
                for (const c of e.classList) {
                  ad = ad || ads.has('.'+c);
                  notice = notice || notices.has('.'+c);
                }
                if (!ad && !notice) {
                  if (hidden.has(e)) reveal.push(e);
                  return;
                }
                if (!e.isConnected || e.closest('dialog,[aria-modal=true],[inert],'+editors) ||
                    e.querySelector('main,article,video,audio,form,dialog,'+editors)) {
                  if (hidden.has(e)) reveal.push(e);
                  return;
                }
                const r = e.getBoundingClientRect();
                if (!r.width || !r.height || r.height > innerHeight * (notice ? .32 : .55)) return;
                if (notice) {
                  if (!/cookie|куки/i.test(e.textContent) || getComputedStyle(e).position !== 'fixed' ||
                      document.querySelector('dialog[open],[aria-modal=true],[inert]')) return;
                  if ([document.body,document.documentElement].some(n =>
                      ['hidden','clip'].includes(getComputedStyle(n).overflowY) || getComputedStyle(n).position==='fixed')) return;
                  if (document.elementsFromPoint(innerWidth/2,innerHeight/2).some(n =>
                      getComputedStyle(n).position==='fixed')) return;
                }
                hide.push(e);
              }
              function scan(root) {
                inspect(root);
                for (const e of root.querySelectorAll('[class],[id],['+marker+']')) inspect(e);
              }
              const pending = new Map();
              let scheduled = false;
              const observer = new MutationObserver(records => {
                for (const record of records) {
                  const container = record.target.closest('['+marker+']');
                  if (container && !pending.has(container)) pending.set(container,false);
                  if (record.type==='attributes') { if (!pending.has(record.target)) pending.set(record.target,false); }
                  else for (const node of record.addedNodes) if(node.nodeType===1) pending.set(node,true);
                }
                if (scheduled || !pending.size) return;
                scheduled = true;
                requestAnimationFrame(() => {
                  scheduled = false;
                  for (const [e,deep] of pending) {
                    if (!e.isConnected) continue;
                    let parent = e.parentElement;
                    while (parent && !pending.get(parent)) parent = parent.parentElement;
                    if (!parent) deep ? scan(e) : inspect(e);
                  }
                  applyChanges();
                  pending.clear();
                });
              });
              scan(document.body);
              applyChanges();
              observer.observe(document.body,{childList:true,subtree:true,attributeFilter:['id','class','contenteditable','role']});
              window[id] = () => {
                observer.disconnect();
                pending.clear();
                style.remove();
                for (const e of document.querySelectorAll('['+marker+']')) restore(e);
                delete window[id];
              };
              return true;
            })()
        """) { result ->
            if (result == "true" && page.styleGeneration == generation && page.documentId == document) page.styledDocument = document
        }
    }
}
