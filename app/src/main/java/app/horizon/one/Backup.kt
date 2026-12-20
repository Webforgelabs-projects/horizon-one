package app.horizon.one

import android.util.JsonWriter
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal data class BackupData(val entries: List<Entry>, val settings: Map<String, String>, val history: List<Visit>?)

internal object Backup {
    private val plain = "HORIZON1".encodeToByteArray()
    private val encrypted = "HORIZONE".encodeToByteArray()
    private const val byteLimit = 48 * 1024 * 1024
    private const val rounds = 600_000
    private val settings = mapOf(
        "spaceLayout" to setOf("grid", "list"),
        "theme" to setOf("system", "light", "dark"),
        "language" to setOf("system", "en", "ru"),
        "animations" to setOf("true", "false"),
        "address" to setOf("top", "bottom"),
        "cleanup" to setOf("never","day","week","month","quarter"),
        "sleepTabs" to setOf("auto", "10", "30", "60", "never"),
        "blockAds" to setOf("true", "false"),
        "blockTrackers" to setOf("true", "false"),
        "hideBanners" to setOf("true", "false"),
        "autoHide" to setOf("true", "false"),
        "pullRefresh" to setOf("true", "false"),
        "restore" to setOf("true", "false"),
        "popups" to setOf("true", "false"),
        "cookies" to setOf("partitioned", "firstParty", "block"),
        "tracking" to setOf("true", "false"),
        "engine" to (Address.engines.keys + "custom"),
        "historyLimit" to limits.map(Int::toString).toSet(),
        "tabLimit" to TabCreationPolicy.limits.map(Int::toString).toSet()
    )

    private fun cipher(mode: Int, password: CharArray, salt: ByteArray, nonce: ByteArray): Cipher {
        val spec = PBEKeySpec(password, salt, rounds, 256)
        val encoded = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(encoded, "AES"), GCMParameterSpec(128, nonce))
                updateAAD(encrypted + salt + nonce)
            }
        } finally {
            encoded.fill(0)
        }
    }

    fun write(output: OutputStream, store: Store, includeHistory: Boolean, password: CharArray) {
        if (password.isNotEmpty()) {
            val random = SecureRandom()
            val salt = ByteArray(16).also(random::nextBytes)
            val nonce = ByteArray(12).also(random::nextBytes)
            output.write(encrypted + salt + nonce)
            val payload = boundedOutput()
            stream(payload, store, includeHistory)
            val bytes = payload.toByteArray()
            try {
                output.write(cipher(Cipher.ENCRYPT_MODE, password, salt, nonce).doFinal(bytes))
            } finally {
                bytes.fill(0)
            }
        } else {
            val payload = boundedOutput()
            stream(payload, store, includeHistory)
            val bytes = payload.toByteArray()
            output.write(plain)
            output.write(MessageDigest.getInstance("SHA-256").digest(bytes))
            output.write(bytes)
        }
    }

    private fun stream(output: OutputStream, store: Store, includeHistory: Boolean) {
        JsonWriter(output.writer(Charsets.UTF_8)).use { writer ->
            writer.beginObject().name("version").value(1L).name("settings").beginObject()
            store.settings().forEach { (key, value) ->
                if (key in settings || key == "custom") writer.name(key).value(value)
            }
            writer.endObject().name("entries").beginArray()
            portableKinds.forEach { kind ->
                store.entries(kind).forEach { item ->
                    writer.beginObject().name("kind").value(item.kind).name("id").value(item.id)
                        .name("folder").value(item.folder).name("title").value(item.title)
                        .name("url").value(item.url).name("order").value(item.order).endObject()
                }
            }
            writer.endArray()
            if (includeHistory) {
                writer.name("history").beginArray()
                store.walkVisits { writer.beginObject().name("url").value(it.url).name("title").value(it.title)
                    .name("date").value(it.date).endObject() }
                writer.endArray()
            }
            writer.endObject()
        }
    }

    fun read(input: InputStream, password: CharArray): BackupData {
        val magic = readHeader(input, 8)
        val bytes = when {
            magic.contentEquals(encrypted) -> {
                require(password.isNotEmpty())
                val salt = readHeader(input, 16)
                val nonce = readHeader(input, 12)
                cipher(Cipher.DECRYPT_MODE, password, salt, nonce).doFinal(readBounded(input))
            }
            magic.contentEquals(plain) -> {
                val digest = readHeader(input, 32)
                readBounded(input).also { require(MessageDigest.isEqual(digest, MessageDigest.getInstance("SHA-256").digest(it))) }
            }
            else -> error("Unsupported backup")
        }
        return try {
            parse(JSONObject(bytes.toString(Charsets.UTF_8)))
        } finally {
            bytes.fill(0)
        }
    }

    private fun parse(root: JSONObject): BackupData {
        require(root.getInt("version") == 1)
        val prefs = root.getJSONObject("settings")
        val cleanSettings = prefs.keys().asSequence().associateWith {
            val value = prefs.getString(it)
            require(if (it == "custom") value.length <= 4096 && Address.template(value) else settings[it]?.contains(value) == true)
            value
        }
        require(cleanSettings["engine"] != "custom" || "custom" in cleanSettings)
        val items = root.getJSONArray("entries").objects(100_000).map {
            val kind = it.getString("kind").also { k -> require(k in portableKinds) }
            val id = it.getString("id").also { id -> require(id.length in 1..64) }
            val folder = it.getString("folder").also { folder -> require(folder.length <= 64) }
            val title = it.getString("title").also { title -> require(title.length <= 4096) }
            val raw = it.getString("url").also { url -> require(url.length <= 32768) }
            val url = if (raw.isEmpty() && kind in setOf(TAB, TAB_FOLDER, BOOKMARK_FOLDER)) "" else requireNotNull(Address.web(raw))
            require(kind !in setOf(TAB_FOLDER, BOOKMARK_FOLDER) || url.isEmpty())
            Entry(kind, id, folder, title, url, it.getLong("order"))
        }
        val itemsById = items.associateBy(Entry::id)
        require(itemsById.size == items.size)
        items.filter { it.folder.isNotEmpty() }.forEach {
            val expected = when (it.kind) {
                TAB -> TAB_FOLDER
                BOOKMARK -> BOOKMARK_FOLDER
                else -> error("Unexpected folder")
            }
            require(itemsById[it.folder]?.kind == expected)
        }
        val history = root.optJSONArray("history")?.objects(250_000)?.map {
            val url = requireNotNull(Address.web(it.getString("url").also { url -> require(url.length <= 32768) }))
            Visit(0, url, it.getString("title").also { title -> require(title.length <= 4096) }, it.getLong("date"))
        }
        return BackupData(items, cleanSettings, history)
    }

    private fun JSONArray.objects(max: Int): List<JSONObject> {
        require(length() <= max)
        return List(length(), ::getJSONObject)
    }

    fun readHeader(input: InputStream, size: Int): ByteArray {
        val bytes = ByteArray(size)
        java.io.DataInputStream(input).readFully(bytes)
        return bytes
    }

    private fun boundedOutput(): ByteArrayOutputStream = object : ByteArrayOutputStream() {
        override fun write(value: Int) {
            require(size() < byteLimit - 64)
            super.write(value)
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            require(length <= byteLimit - 64 - size())
            super.write(bytes, offset, length)
        }
    }

    fun readBounded(input: InputStream): ByteArray {
        val result = ByteArrayOutputStream()
        val block = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(block)
            if (count == -1) break
            require(result.size() + count <= byteLimit)
            result.write(block, 0, count)
        }
        return result.toByteArray()
    }
}
