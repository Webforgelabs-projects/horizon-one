package app.horizon.one

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebStorage
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object Protection {
    private val pending = mutableMapOf<LocalDate, Long>()
    private var scheduled = false
    private val timer by lazy { Handler(Looper.getMainLooper()) }
    private fun prefs(context: Context) = context.getSharedPreferences("protection", 0)

    @Synchronized fun blocked(context: Context) {
        val day = LocalDate.now()
        pending[day] = (pending[day] ?: 0) + 1
        if (!scheduled) {
            scheduled = true
            timer.postDelayed({ flush(context) }, 5000)
        }
    }

    @Synchronized fun flush(context: Context) {
        scheduled = false
        if (pending.isEmpty()) return
        val p = prefs(context)
        val edit = p.edit().putLong("total", p.getLong("total", 0) + pending.values.sum())
        val today = LocalDate.now()
        for ((day, count) in pending) edit.putLong(day.toString(), p.getLong(day.toString(), 0) + count)
        p.all.keys.filter { it != "total" && it < today.minusDays(6).toString() }.forEach { edit.remove(it) }
        edit.apply()
        pending.clear()
    }

    @Synchronized fun reset(context: Context) {
        pending.clear()
        prefs(context).edit().clear().apply()
    }

    @Synchronized fun read(context: Context): Pair<Long,List<Long>> {
        flush(context)
        val p = prefs(context)
        val today = LocalDate.now()
        return p.getLong("total", 0) to (6 downTo 0).map { p.getLong(today.minusDays(it.toLong()).toString(), 0) }
    }
}

internal fun MainActivity.dashboard() {
    val body = scroll()
    heading(body, b("Protection", "Защита"))
    val policy = browser.blocking
    val status = listOfNotNull(if (policy.ads) b("Ads","Реклама") else null,
        if (policy.trackers) b("Trackers","Трекеры") else null).joinToString(" · ")
    val box = line(true).apply {
        setPadding(dp(18),dp(18),dp(18),dp(18))
        background = material(colors.surface,dp(20).toFloat())
    }
    body.addView(box)
    addText(box,status.ifEmpty { b("Network blocking off","Сетевая блокировка выключена") },14f,muted=true)
    db({ Protection.read(applicationContext) }) { (total, days) ->
        if (!box.isAttachedToWindow) return@db
        addText(box,"%,d".format(total),34f,bold=true)
        addText(box,b("Requests blocked in total","Всего заблокировано запросов"),14f,muted=true)
        spacer(box,22)
        addText(box,b("Last 7 days","За 7 дней")+" · "+days.sum(),16f,bold=true)
        val peak = days.maxOrNull()?.coerceAtLeast(1) ?: 1
        val format = DateTimeFormatter.ofPattern("EEE d", Locale.forLanguageTag(b("en","ru")))
        days.forEachIndexed { index,n ->
            val row = line()
            row.addView(label(LocalDate.now().minusDays(6L-index).format(format),13f,colors.muted),android.widget.LinearLayout.LayoutParams(dp(62),-2))
            val track = android.widget.FrameLayout(this).apply { background=shape(colors.line,dp(4).toFloat()) }
            row.addView(track,android.widget.LinearLayout.LayoutParams(0,dp(7),1f))
            track.addView(android.view.View(this).apply { background=shape(colors.accent,dp(4).toFloat()) })
            track.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ ->
                val bar=track.getChildAt(0)
                val width=(track.width*n.toDouble()/peak).toInt()
                if(bar.layoutParams.width!=width) bar.layoutParams=bar.layoutParams.apply { this.width=width }
            }
            row.addView(label("   $n",13f,bold=true))
            box.addView(row,android.widget.LinearLayout.LayoutParams(-1,dp(34)))
        }
    }
    spacer(body,14)
    addText(body,b("Only blocked network requests in regular tabs count. No addresses are stored.",
        "Учитываются только заблокированные сетевые запросы обычных вкладок. Адреса не сохраняются."),14f,muted=true)
    spacer(body,18)
    body.addView(button(b("Reset statistics","Сбросить статистику")) {
        confirm(b("Reset statistics?","Сбросить статистику?"),b("This cannot be undone.","Это действие нельзя отменить.")) {
            db({ Protection.reset(applicationContext) }) { if(screen=="protection") render() }
        }
    })
}

internal fun MainActivity.clearSite(page: Page) {
    val url = page.session.url?.let(Address::web) ?: return
    val domain = android.net.Uri.parse(url).host ?: return
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
        notice(b("Update WebView for site-specific removal. No data cleared.",
            "Обновите WebView для выборочной очистки. Данные сохранены."))
        return
    }
    confirm(b("Clear site data?","Очистить данные сайта?"),
        b("$domain\nWebView clears cookies and storage for the entire site, including related subdomains. You may be signed out.",
            "$domain\nWebView удалит cookies и хранилища всего сайта, включая связанные поддомены. Возможен выход из аккаунта.")) {
        if (browser.visible !== page || page.crashed || page.session.url != url) return@confirm
        runCatching {
            val storage = if(page.private) WebViewCompat.getProfile(page.session).webStorage else WebStorage.getInstance()
            WebStorageCompat.deleteBrowsingDataForSite(storage,url) {
                if(!isDestroyed && browser.visible===page && !page.crashed && page.session.url==url) {
                    notice(b("Site data cleared","Данные сайта удалены"))
                    page.session.reload()
                }
            }
        }.onFailure { notice(b("Could not clear this site","Не удалось очистить данные сайта")) }
    }
}
