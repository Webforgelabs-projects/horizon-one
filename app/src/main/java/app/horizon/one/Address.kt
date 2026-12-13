package app.horizon.one

import java.net.IDN
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

internal object Address {
    val engines = linkedMapOf(
        "Google" to "https://www.google.com/search?q={query}",
        "Bing" to "https://www.bing.com/search?q={query}",
        "DuckDuckGo" to "https://duckduckgo.com/?q={query}",
        "Brave Search" to "https://search.brave.com/search?q={query}",
        "Яндекс" to "https://yandex.ru/search/?text={query}",
        "Yahoo" to "https://search.yahoo.com/search?p={query}",
        "Startpage" to "https://www.startpage.com/sp/search?query={query}"
    )
    private val explicitScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val hostWithPort = Regex("^[^/\\s@:]+:[0-9]+(?:[/?#].*)?$")

    fun web(raw: String): String? {
        if (raw.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
        val value = runCatching { URI(raw) }.getOrNull() ?: return null
        val scheme = value.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val authority = value.rawAuthority ?: return null
        if ('@' in authority || '%' in authority) return null
        val split = if (authority.startsWith("[")) authority.indexOf(']').let {
            if (it < 0) return null else it + 1
        } else authority.indexOf(':').let { if (it < 0) authority.length else it }
        val host = authority.substring(0, split)
        val port = authority.substring(split)
        if (port.isNotEmpty() && (!port.startsWith(":") || port.drop(1).toIntOrNull() !in 1..65535)) return null
        val ascii = if (host.startsWith("[")) host else runCatching {
            IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES)
        }.getOrNull()?.takeIf { it.isNotBlank() && it.length <= 253 } ?: return null
        val path = value.rawPath.orEmpty()
        val query = value.rawQuery?.let { "?$it" }.orEmpty()
        val fragment = value.rawFragment?.let { "#$it" }.orEmpty()
        return runCatching { URI("$scheme://$ascii$port$path$query$fragment").toASCIIString() }.getOrNull()
    }

    fun template(value: String): Boolean {
        if (value.windowed(7).count { it == "{query}" } != 1) return false
        val endpoint = web(value.replace("{query}", "horizon-query")) ?: return false
        val uri = URI(endpoint)
        return uri.scheme == "https" && !uri.rawAuthority.contains("horizon-query") &&
            (uri.rawPath.contains("horizon-query") || uri.rawQuery.orEmpty().contains("horizon-query"))
    }

    fun suggestible(query: String) = query.length in 2..120 && query.any(Char::isLetter) &&
        query.all { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '\'' } &&
        !query.startsWith("localhost", ignoreCase = true)

    fun direct(input: String): String? {
        web(input)?.let { return it }
        if (input.any(Char::isWhitespace) || explicitScheme.containsMatchIn(input) && !hostWithPort.matches(input)) return null
        val host = input.substringBefore('/').substringBefore('?').substringBefore('#')
        if (host.contains('.') || host.startsWith("[") || host.equals("localhost", true) ||
            hostWithPort.matches(input) || (input.contains('/') && !input.startsWith('/'))) {
            return web("https://$input")
        }
        return null
    }

    fun resolve(raw: String, engine: String, custom: String): String? {
        val input = raw.trim()
        if (input.isEmpty() || input.any(Char::isISOControl)) return null
        direct(input)?.let { return it }
        if (explicitScheme.containsMatchIn(input) && !hostWithPort.matches(input)) return null
        val template = if (engine == "custom" && template(custom)) custom else engines[engine] ?: engines.getValue("Google")
        return search(input, template)
    }

    fun search(input: String, template: String): String? {
        if (input.isBlank() || input.any(Char::isISOControl)) return null
        return web(template.replace("{query}", URLEncoder.encode(input, StandardCharsets.UTF_8.name())))
    }
}

internal fun origin(url: String): String? {
    val uri = Address.web(url)?.let(java.net.URI::create) ?: return null
    val host = uri.host?.lowercase(java.util.Locale.ROOT) ?: return null
    val scheme = uri.scheme ?: return null
    val port = if (uri.port >= 0) uri.port else if (scheme == "https") 443 else 80
    return "$scheme://$host:$port"
}

internal fun mayForwardCookies(page: String, download: String, policy: String): Boolean {
    val source = origin(page) ?: return false
    return policy != "block" && source.startsWith("https://") && source == origin(download)
}
