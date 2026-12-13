package app.horizon.one

import java.net.IDN

internal fun siteName(value: String): String? = runCatching {
    val raw = value.trim().let { if ("://" in it) it else "https://$it" }
    val uri = java.net.URI(raw)
    require(uri.scheme.lowercase() in setOf("https", "http"))
    val authority = requireNotNull(uri.rawAuthority)
    require('@' !in authority && '%' !in authority)
    if (':' in authority) require(authority.substringAfter(':').toInt() in 1..65535)
    IDN.toASCII(authority.substringBefore(':').removeSuffix("."), IDN.USE_STD3_ASCII_RULES)
        .lowercase().also { require(it.length in 1..253 && !it.endsWith('.')) }
}.getOrNull()

internal object Resource {
    const val SCRIPT = "script"
    const val IMAGE = "image"
    const val FRAME = "subdocument"
    const val FETCH = "xmlhttprequest"
    const val STYLE = "stylesheet"
    const val MEDIA = "media"
    const val FONT = "font"
    const val OTHER = "other"

    fun type(path: String, dest: String?, accept: String?): String = when (dest) {
        "script", "worker", "sharedworker" -> SCRIPT
        "image" -> IMAGE
        "iframe", "frame" -> FRAME
        "empty" -> FETCH
        "style" -> STYLE
        "audio", "video" -> MEDIA
        "font" -> FONT
        else -> when {
            accept?.startsWith("image/") == true -> IMAGE
            accept?.startsWith("text/css") == true -> STYLE
            accept?.startsWith("text/html") == true -> FRAME
            else -> when (path.substringAfterLast('.', "").lowercase()) {
                "js", "mjs" -> SCRIPT
                "png", "jpg", "webp", "gif", "svg", "jpeg", "avif" -> IMAGE
                "css" -> STYLE
                "woff", "woff2", "ttf" -> FONT
                "webm", "mp4", "mp3", "m3u8" -> MEDIA
                "json" -> FETCH
                else -> OTHER
            }
        }
    }
}
