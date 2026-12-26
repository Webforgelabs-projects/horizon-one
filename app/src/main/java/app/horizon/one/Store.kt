package app.horizon.one

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

internal const val TAB = "tab"
internal const val TAB_FOLDER = "tabFolder"
internal const val BOOKMARK = "bookmark"
internal const val BOOKMARK_FOLDER = "bookmarkFolder"
internal const val SHORTCUT = "shortcut"
internal const val DOWNLOAD = "download"
internal val portableKinds = setOf(TAB, TAB_FOLDER, BOOKMARK, BOOKMARK_FOLDER, SHORTCUT)
internal val limits = listOf(0, 100, 500, 1_000, 5_000, 10_000, -1)

internal data class Entry(
    val kind: String,
    val id: String = UUID.randomUUID().toString(),
    val folder: String = "",
    val title: String = "",
    val url: String = "",
    val order: Long = System.currentTimeMillis(),
    val extra: String = ""
)
internal data class Visit(val id: Long, val url: String, val title: String, val date: Long)

internal class Store(context: Context) : SQLiteOpenHelper(context, "horizon.db", null, 1) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE entries(id TEXT PRIMARY KEY, kind TEXT NOT NULL, folder TEXT NOT NULL, title TEXT NOT NULL, url TEXT NOT NULL, position INTEGER NOT NULL, extra TEXT NOT NULL)")
        db.execSQL("CREATE INDEX entries_order ON entries(kind, folder, position)")
        db.execSQL("CREATE TABLE history(id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT NOT NULL, title TEXT NOT NULL, date INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE settings(name TEXT PRIMARY KEY, value TEXT NOT NULL)")
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (!db.isReadOnly && db.rawQuery("SELECT 1 FROM settings WHERE name='background'", null).use { it.moveToFirst() }) {
            db.delete("settings", "name='background'", null)
        }
        if (!db.isReadOnly && db.rawQuery("SELECT 1 FROM entries WHERE kind='closed' LIMIT 1", null).use { it.moveToFirst() }) {
            db.delete("entries", "kind='closed'", null)
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Unsupported database upgrade")
    }

    fun entries(kind: String): List<Entry> =
        readableDatabase.rawQuery("SELECT * FROM entries WHERE kind=? ORDER BY position,id", arrayOf(kind)).use {
            buildList { while (it.moveToNext()) add(Entry(it.getString(1), it.getString(0), it.getString(2), it.getString(3), it.getString(4), it.getLong(5), it.getString(6))) }
        }

    fun put(entry: Entry) {
        val values = ContentValues().apply {
            put("id", entry.id)
            put("kind", entry.kind)
            put("folder", entry.folder)
            put("title", entry.title)
            put("url", entry.url)
            put("position", entry.order)
            put("extra", entry.extra)
        }
        check(writableDatabase.insertWithOnConflict("entries", null, values, SQLiteDatabase.CONFLICT_REPLACE) >= 0)
    }

    var iconsDirty = false
        private set

    fun sweepIcons(icons: Favicons) {
        if (!iconsDirty) return
        iconsDirty=false
        icons.removeUnused(this)
    }

    fun remove(id: String) {
        iconsDirty=true
        writableDatabase.delete("entries", "id=?", arrayOf(id))
    }

    fun replaceEntries(old: Collection<String>, replacement: Entry? = null) = atomic {
        replacement?.let(::put)
        old.forEach(::remove)
    }

    fun putAll(entries: Collection<Entry>) = atomic { entries.forEach(::put) }

    fun set(name: String, value: String) {
        val data = ContentValues().apply {
            put("name", name)
            put("value", value)
        }
        check(writableDatabase.insertWithOnConflict("settings", null, data, SQLiteDatabase.CONFLICT_REPLACE) >= 0)
    }

    fun settings(): Map<String, String> =
        readableDatabase.rawQuery("SELECT name,value FROM settings", null).use {
            buildMap { while (it.moveToNext()) put(it.getString(0), it.getString(1)) }
        }

    fun count(): Long = readableDatabase.rawQuery("SELECT count(*) FROM history", null).use {
        it.moveToFirst()
        it.getLong(0)
    }

    fun visits(query: String, before: Long?, size: Int): List<Visit> {
        val pattern = "%" + query.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%"
        return readableDatabase.rawQuery(
            "SELECT id,url,title,date FROM history WHERE id<? AND (title LIKE ? ESCAPE '!' OR url LIKE ? ESCAPE '!') ORDER BY id DESC LIMIT ?",
            arrayOf((before ?: Long.MAX_VALUE).toString(), pattern, pattern, size.toString())
        ).use { c -> buildList { while (c.moveToNext()) add(c.visit()) } }
    }

    fun visitIds(query: String): Set<Long> {
        val pattern = "%" + query.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%"
        return readableDatabase.rawQuery(
            "SELECT id FROM history WHERE title LIKE ? ESCAPE '!' OR url LIKE ? ESCAPE '!'",
            arrayOf(pattern, pattern)
        ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getLong(0)) } }
    }

    private fun Cursor.visit() = Visit(getLong(0), getString(1), getString(2), getLong(3))

    fun walkVisits(visit: (Visit) -> Unit) {
        readableDatabase.rawQuery("SELECT id,url,title,date FROM history ORDER BY id", null).use {
            while (it.moveToNext()) visit(it.visit())
        }
    }

    private fun insertVisit(url: String, title: String, date: Long) {
        writableDatabase.insertOrThrow("history", null, ContentValues().apply {
            put("url", url)
            put("title", title)
            put("date", date)
        })
    }

    fun record(url: String, title: String) = atomic {
        val limit = historyLimit()
        if (limit != 0) {
            insertVisit(url, title, System.currentTimeMillis())
            prune(limit)
        }
    }

    private fun historyLimit(): Int = readableDatabase.rawQuery(
        "SELECT value FROM settings WHERE name='historyLimit'", null
    ).use { if (it.moveToFirst()) it.getString(0).toInt() else 1_000 }

    private fun prune(limit: Int) {
        if (limit == 0) clearHistory()
        if (limit > 0) writableDatabase.execSQL(
            "DELETE FROM history WHERE id <= (SELECT id FROM history ORDER BY id DESC LIMIT 1 OFFSET ?)",
            arrayOf(limit)
        )
    }

    fun setLimit(limit: Int) = atomic {
        require(limit in limits)
        iconsDirty=true
        set("historyLimit", limit.toString())
        prune(limit)
    }

    fun deleteVisits(ids: Set<Long>) = atomic {
        iconsDirty=true
        ids.forEach { writableDatabase.delete("history", "id=?", arrayOf(it.toString())) }
    }

    fun undoVisits(entries: List<Visit>) = atomic {
        val limit = historyLimit()
        if (limit != 0) {
            entries.forEach {
                writableDatabase.execSQL("INSERT OR IGNORE INTO history(id,url,title,date) VALUES(?,?,?,?)",
                    arrayOf<Any>(it.id, it.url, it.title, it.date))
            }
            prune(limit)
        }
    }

    fun clearHistory() {
        iconsDirty=true
        writableDatabase.delete("history", null, null)
    }

    fun closeTabs(tabs: List<Entry>) = atomic {
        tabs.forEach { remove(it.id) }
    }

    fun removeFolder(folder: Entry, members: List<Entry>, delete: Boolean) = atomic {
        remove(folder.id)
        members.forEach { if (delete) remove(it.id) else put(it.copy(folder = "")) }
    }

    fun restore(backup: BackupData, replace: Boolean) = atomic {
        if (replace) {
            writableDatabase.delete("entries", "kind IN ('tab','tabFolder','bookmark','bookmarkFolder','shortcut')", null)
            if (backup.history != null) clearHistory()
            // Preserve local preferences omitted by older or partial backups.
            backup.settings.forEach(::set)
        } else {
            val existing = settings()
            backup.settings.filterKeys { it !in existing }.forEach(::set)
        }
        val ids = mutableMapOf<String,String>()
        val available = if (replace) emptyMap() else portableKinds.flatMap(::entries)
            .groupBy { it.copy(id="") }.mapValues { java.util.ArrayDeque(it.value) }
        val source = backup.entries.associateBy(Entry::id)
        fun restoreItem(item:Entry):String = ids.getOrPut(item.id) {
            val folder = source[item.folder]?.let(::restoreItem).orEmpty()
            val extra = if(item.kind==BOOKMARK_FOLDER && item.extra.startsWith("parent:"))
                source[item.extra.removePrefix("parent:")]?.let { "parent:"+restoreItem(it) }.orEmpty()
                else item.extra
            val key = item.copy(id="",folder=folder,extra=extra)
            available[key]?.pollFirst()?.id ?: key.copy(id=UUID.randomUUID().toString()).also(::put).id
        }
        backup.entries.forEach { restoreItem(it) }
        backup.history?.let { visits ->
            val counts = if (replace) mutableMapOf() else visits.groupingBy { it }.eachCount().mapValues { 0 }.toMutableMap()
            if (!replace) walkVisits { old ->
                val key=old.copy(id=0)
                counts[key]?.let { counts[key]=it+1 }
            }
            visits.forEach {
                val n=counts[it] ?: 0
                if(n>0) counts[it]=n-1 else insertVisit(it.url,it.title,it.date)
            }
        }
        prune(historyLimit())
    }

    private inline fun atomic(action: () -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            action()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
