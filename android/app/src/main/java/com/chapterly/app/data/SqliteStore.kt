package com.chapterly.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteFullException
import android.database.sqlite.SQLiteOpenHelper
import com.chapterly.app.reader.Account
import com.chapterly.app.reader.LibraryNovel
import com.chapterly.app.reader.OutboxEntry
import com.chapterly.app.reader.Position
import com.chapterly.app.reader.ReaderPosition
import com.chapterly.app.reader.ReaderStore
import com.chapterly.app.reader.StorageFullException
import com.chapterly.app.reader.StoredChapter
import com.chapterly.app.reader.TocEntry
import com.chapterly.app.reader.apiJson
import com.chapterly.app.reader.mergeOutbox
import com.chapterly.app.reader.rowJson
import com.chapterly.app.reader.MAX_RUNS
import com.chapterly.app.reader.SyncRun
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The phone's copy of the reader data (web lib/reader/idb.ts): library, tocs, chapters, unsent progress, pins.
 * Per device, not per user: sign-out deletes the whole database ([wipe]).
 */
class SqliteStore(context: Context) : ReaderStore {
    private val helper = object : SQLiteOpenHelper(context, NAME, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE kv (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("CREATE TABLE chapters (id INTEGER PRIMARY KEY, novel_id INTEGER NOT NULL, idx INTEGER NOT NULL, title TEXT, html TEXT NOT NULL)")
            db.execSQL("CREATE INDEX chapters_novel ON chapters (novel_id)")
            db.execSQL("""CREATE TABLE outbox (novel_id INTEGER PRIMARY KEY, chapter_id INTEGER NOT NULL, idx INTEGER NOT NULL,
                fraction REAL NOT NULL, read_at TEXT NOT NULL, force INTEGER NOT NULL, uid INTEGER)""")
            db.execSQL("CREATE TABLE pins (novel_id INTEGER PRIMARY KEY)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }
    private val appContext = context.applicationContext
    override val syncLock = Mutex()

    private suspend fun <T> io(block: SQLiteDatabase.() -> T): T = withContext(Dispatchers.IO) { helper.writableDatabase.block() }

    private fun SQLiteDatabase.getKv(key: String): String? =
        rawQuery("SELECT value FROM kv WHERE key = ?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }

    private fun SQLiteDatabase.setKv(key: String, value: String) =
        insertWithOnConflict("kv", null, ContentValues().apply { put("key", key); put("value", value) }, SQLiteDatabase.CONFLICT_REPLACE)

    override suspend fun getLibrary() = io { getKv("library")?.let { rowJson.decodeFromString<List<LibraryNovel>>(it) } }
    override suspend fun setLibrary(lib: List<LibraryNovel>) { io { setKv("library", rowJson.encodeToString(lib)) } }

    override suspend fun applyPosition(p: ReaderPosition) {
        val lib = getLibrary() ?: return
        setLibrary(lib.map {
            if (it.id != p.novelId) it
            else it.copy(progressChapterId = p.chapterId, progressIdx = p.idx, progressFraction = p.fraction, readAt = p.readAt)
        })
    }

    override suspend fun getToc(novelId: Long) = io { getKv("toc:$novelId")?.let { apiJson.decodeFromString<List<TocEntry>>(it) } }
    override suspend fun setToc(novelId: Long, toc: List<TocEntry>) { io { setKv("toc:$novelId", apiJson.encodeToString(toc)) } }

    override suspend fun cachedChapterIds(novelId: Long) = io {
        rawQuery("SELECT id FROM chapters WHERE novel_id = ?", arrayOf(novelId.toString())).use { c ->
            buildSet { while (c.moveToNext()) add(c.getLong(0)) }
        }
    }

    override suspend fun getChapter(id: Long) = io {
        rawQuery("SELECT id, novel_id, idx, title, html FROM chapters WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (!c.moveToFirst()) null
            else StoredChapter(c.getLong(0), c.getLong(1), c.getInt(2), if (c.isNull(3)) null else c.getString(3), c.getString(4))
        }
    }

    override suspend fun putChapters(list: List<StoredChapter>) = try { savePut(list) } catch (_: SQLiteFullException) { throw StorageFullException() }

    private suspend fun savePut(list: List<StoredChapter>) = io {
        beginTransaction()
        try {
            for (ch in list) {
                insertWithOnConflict("chapters", null, ContentValues().apply {
                    put("id", ch.id); put("novel_id", ch.novelId); put("idx", ch.idx); put("title", ch.title); put("html", ch.html)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            setTransactionSuccessful()
        } finally {
            endTransaction()
        }
    }

    override suspend fun deleteChapters(ids: List<Long>) = io {
        ids.chunked(500).forEach { part -> execSQL("DELETE FROM chapters WHERE id IN (${part.joinToString(",")})") }
    }

    private fun SQLiteDatabase.outboxWhere(where: String, args: Array<String>): List<OutboxEntry> =
        rawQuery("SELECT novel_id, chapter_id, idx, fraction, read_at, force, uid FROM outbox $where", args).use { c ->
            buildList {
                while (c.moveToNext()) add(OutboxEntry(
                    Position(c.getLong(0), c.getLong(1), c.getInt(2), c.getDouble(3)), c.getString(4), c.getInt(5) == 1,
                    if (c.isNull(6)) null else c.getLong(6),
                ))
            }
        }

    override suspend fun outbox() = io { outboxWhere("", emptyArray()) }
    override suspend fun getOutbox(novelId: Long) = io { outboxWhere("WHERE novel_id = ?", arrayOf(novelId.toString())).firstOrNull() }

    override suspend fun queue(e: OutboxEntry) = io {
        beginTransaction()
        try {
            val m = mergeOutbox(outboxWhere("WHERE novel_id = ?", arrayOf(e.pos.novelId.toString())).firstOrNull(), e)
            insertWithOnConflict("outbox", null, ContentValues().apply {
                put("novel_id", m.pos.novelId); put("chapter_id", m.pos.chapterId); put("idx", m.pos.idx)
                put("fraction", m.pos.fraction); put("read_at", m.readAt); put("force", if (m.force) 1 else 0); put("uid", m.uid)
            }, SQLiteDatabase.CONFLICT_REPLACE)
            setTransactionSuccessful()
        } finally {
            endTransaction()
        }
    }

    override suspend fun clearOutbox(novelId: Long, readAt: String) {
        io { delete("outbox", "novel_id = ? AND read_at = ?", arrayOf(novelId.toString(), readAt)) }
    }

    override suspend fun pins() = io {
        rawQuery("SELECT novel_id FROM pins", null).use { c -> buildSet { while (c.moveToNext()) add(c.getLong(0)) } }
    }

    override suspend fun setPin(novelId: Long, on: Boolean) {
        io {
            if (on) insertWithOnConflict("pins", null, ContentValues().apply { put("novel_id", novelId) }, SQLiteDatabase.CONFLICT_IGNORE)
            else delete("pins", "novel_id = ?", arrayOf(novelId.toString()))
        }
    }

    override suspend fun deleteNovel(novelId: Long) = io {
        val id = arrayOf(novelId.toString())
        delete("chapters", "novel_id = ?", id)
        delete("kv", "key = ?", arrayOf("toc:$novelId"))
        delete("outbox", "novel_id = ?", id)
        delete("pins", "novel_id = ?", id)
        Unit
    }

    override suspend fun getAccount() = io { getKv("account")?.let { apiJson.decodeFromString<Account>(it) } }
    override suspend fun setAccount(a: Account) { io { setKv("account", apiJson.encodeToString(a)) } }
    override suspend fun cleanVersion() = io { getKv("clean_version")?.toIntOrNull() }

    override suspend fun resetChapters(cleanVersion: Int) = io {
        beginTransaction()
        try {
            delete("chapters", null, null)
            setKv("clean_version", cleanVersion.toString())
            setTransactionSuccessful()
        } finally {
            endTransaction()
        }
    }

    override suspend fun runs() = io { runsKv() }
    private fun SQLiteDatabase.runsKv() = getKv("sync_runs")?.let { apiJson.decodeFromString<List<SyncRun>>(it) }.orEmpty()

    override suspend fun logRun(run: SyncRun) = io {
        try {
            setKv("sync_runs", apiJson.encodeToString((listOf(run) + runsKv()).take(MAX_RUNS)))
        } catch (_: SQLiteFullException) { /* history only: never fail a sync over it */ }
        Unit
    }

    /** Sign-out: every cached chapter, toc, the library, unsent progress and pins. */
    suspend fun wipe() = syncLock.withLock {
        withContext(Dispatchers.IO) {
            helper.close()
            appContext.deleteDatabase(NAME)
            Unit
        }
    }

    /** Bytes the database takes on disk (Account tab). */
    fun sizeBytes(): Long = appContext.getDatabasePath(NAME).length()

    private companion object { const val NAME = "chapterly-reader.db" }
}
