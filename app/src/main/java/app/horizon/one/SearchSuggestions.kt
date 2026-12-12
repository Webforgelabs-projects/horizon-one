package app.horizon.one

import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal class SearchSuggestions {
    companion object {
        private val endpoints = mapOf(
            "Google" to "https://suggestqueries.google.com/complete/search?client=firefox&q=",
            "Bing" to "https://api.bing.com/osjson.aspx?query=",
            "DuckDuckGo" to "https://duckduckgo.com/ac/?type=list&q=",
            "Brave Search" to "https://search.brave.com/api/suggest?q=",
            "Яндекс" to "https://suggest.yandex.ru/suggest-ff.cgi?part=",
            "Yahoo" to "https://search.yahoo.com/sugg/gossip/gossip-us-ura/?output=fxjson&command="
        )
        private val workers = Executors.newFixedThreadPool(2)
        fun supports(engine: String) = engine in endpoints
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0
    private var running: Future<*>? = null
    @Volatile private var connection: HttpURLConnection? = null

    fun cancel() {
        generation++
        main.removeCallbacksAndMessages(null)
        running?.cancel(true)
        running = null
        connection?.let { old -> workers.execute { old.disconnect() } }
        connection = null
    }

    fun request(engine: String, query: String, display: (List<String>) -> Unit) {
        val endpoint = endpoints[engine] ?: return
        if (!Address.suggestible(query)) return
        val token = generation
        main.postDelayed({
            if (generation != token) return@postDelayed
            running = workers.submit {
                val answers = runCatching {
                    val http = URL(endpoint + Uri.encode(query)).openConnection() as HttpURLConnection
                    http.instanceFollowRedirects = false
                    http.useCaches = false
                    http.connectTimeout = 2200
                    http.readTimeout = 2200
                    try {
                        if (token != generation) return@submit
                        connection = http
                        if (token != generation || Thread.interrupted() || http.responseCode != 200) return@submit
                        val buffer = CharArray(32768)
                        val size = http.inputStream.reader().use { reader ->
                            var used = 0
                            while (used < buffer.size) {
                                val count = reader.read(buffer, used, buffer.size - used)
                                if (count < 0) break
                                used += count
                            }
                            used
                        }
                        val matches = JSONArray(String(buffer, 0, size)).getJSONArray(1)
                        buildList {
                            for (index in 0 until minOf(10, matches.length())) {
                                val value = matches.opt(index) as? String ?: continue
                                if (value.length in 1..150 && value.none(Char::isISOControl) &&
                                    !value.equals(query, true) && value !in this) add(value)
                                if (this.size == 4) break
                            }
                        }
                    } finally {
                        if (connection === http) connection = null
                        http.disconnect()
                    }
                }.getOrDefault(emptyList())
                main.post { if (generation == token) display(answers) }
            }
        }, 250)
    }
}
