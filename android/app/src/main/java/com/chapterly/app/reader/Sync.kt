package com.chapterly.app.reader

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

// Port of web/lib/reader/sync.ts + fetchChapter.ts. One sync pass: send unsent progress, refresh the library,
// keep the planned chapters on the phone.

/** A non-2xx answer. Subclasses: 401 (signed out) and 400 (never gets better). */
open class HttpException(val code: Int, message: String) : IOException(message)
class AuthException : HttpException(401, "signed out")
class BadRequestException(message: String) : HttpException(400, message)

/** The phone ran out of space while saving chapters. */
class StorageFullException : RuntimeException("storage full")

/** "Can't reach the server": no answer at all, or a gateway answering for it (Cloudflare while the home server is down). */
fun unreachable(e: Throwable) = when (e) {
    is HttpException -> e.code in setOf(502, 503, 504, 530)
    is IOException -> true
    else -> false
}

interface ReaderApi {
    suspend fun library(): List<LibraryNovel>
    suspend fun toc(novelId: Long): List<TocEntry>
    suspend fun chapters(novelId: Long, after: Long?, limit: Int): List<StoredChapter>
    suspend fun putProgress(e: OutboxEntry): ProgressResult
    suspend fun account(): Account
}

interface ReaderStore {
    /** Held by every sync and by the wipe, so the app and the background worker never write at the same time. */
    val syncLock: Mutex
    /** Sync history, newest first, at most [MAX_RUNS]. */
    suspend fun runs(): List<SyncRun>
    suspend fun logRun(run: SyncRun)
    suspend fun getLibrary(): List<LibraryNovel>?
    suspend fun setLibrary(lib: List<LibraryNovel>)
    suspend fun applyPosition(p: ReaderPosition)
    suspend fun getToc(novelId: Long): List<TocEntry>?
    suspend fun setToc(novelId: Long, toc: List<TocEntry>)
    suspend fun cachedChapterIds(novelId: Long): Set<Long>
    suspend fun getChapter(id: Long): StoredChapter?
    suspend fun putChapters(list: List<StoredChapter>)
    suspend fun deleteChapters(ids: List<Long>)
    suspend fun outbox(): List<OutboxEntry>
    suspend fun getOutbox(novelId: Long): OutboxEntry?
    /** Merges with any unsent entry for the same novel (keeps force). */
    suspend fun queue(e: OutboxEntry)
    /** Deletes the entry only if it is still the one sent (same readAt). */
    suspend fun clearOutbox(novelId: Long, readAt: String)
    suspend fun pins(): Set<Long>
    suspend fun setPin(novelId: Long, on: Boolean)
    /** Chapters, toc, outbox entry and pin. */
    suspend fun deleteNovel(novelId: Long)
    suspend fun getAccount(): Account?
    suspend fun setAccount(a: Account)
    /** The server's CLEAN_VERSION the cached chapters were cleaned with. */
    suspend fun cleanVersion(): Int?
    /** Drops every cached chapter and records the new version. */
    suspend fun resetChapters(cleanVersion: Int)
}

/** progressError: progress that couldn't be sent (kept for the next run), e.g. a 403 from a wrong AUTH_URL. */
data class SyncResult(val downloaded: Int, val storageFull: Boolean, val progressError: String?)

/** Chapters the sync keeps on this phone, and how many are already there. */
suspend fun offlineStatus(store: ReaderStore): Count {
    val pins = store.pins()
    var wanted = 0
    var have = 0
    for (n in store.getLibrary().orEmpty()) {
        val toc = store.getToc(n.id) ?: continue
        val c = offlineCount(toc, store.cachedChapterIds(n.id), savedFromLibrary(n), n.id in pins)
        wanted += c.wanted
        have += c.have
    }
    return Count(wanted, have)
}

/** The cached library with this device's unsent progress applied (web `useLibrary`). */
suspend fun localLibrary(store: ReaderStore): List<LibraryNovel> {
    val pending = store.outbox().associateBy { it.pos.novelId }
    return store.getLibrary().orEmpty().map { n -> pending[n.id]?.let { withPending(n, it, store.getToc(n.id)) } ?: n }
}

suspend fun syncOnce(store: ReaderStore, api: ReaderApi, flushOnly: Boolean = false): SyncResult =
    store.syncLock.withLock { syncLocked(store, api, flushOnly) }

private suspend fun syncLocked(store: ReaderStore, api: ReaderApi, flushOnly: Boolean): SyncResult {
    var progressError: String? = null
    for (e in store.outbox()) {
        if (e.uid == null) continue // not stamped yet (Session stamps it once the uid is known); the server would 400 it
        try {
            api.putProgress(e).position?.let { store.applyPosition(it) }
        } catch (err: AuthException) {
            throw err
        } catch (err: BadRequestException) {
            // 400 never gets better (e.g. a wrong phone clock, another user's entry): drop it
        } catch (err: IOException) {
            // Server or config trouble: keep the entry, stop sending, but still refresh and download.
            progressError = err.message
            break
        }
        store.clearOutbox(e.pos.novelId, e.readAt)
    }
    if (flushOnly) return SyncResult(0, false, progressError)

    val account = api.account()
    store.setAccount(account)
    account.cleanVersion?.let { if (it != store.cleanVersion()) store.resetChapters(it) }

    val lib = api.library()
    val ids = lib.map { it.id }.toSet()
    for (n in store.getLibrary().orEmpty()) if (n.id !in ids) store.deleteNovel(n.id)
    for (id in store.pins()) if (id !in ids) store.deleteNovel(id)
    store.setLibrary(lib)

    val pins = store.pins()
    var downloaded = 0
    try {
        for (n in lib) {
            val progress = savedFromLibrary(n)
            val pinned = n.id in pins
            if (progress == null && !pinned) continue
            // The toc lists exactly the fetched chapters, so a cached one is current iff its length matches.
            var toc = store.getToc(n.id)
            if (toc?.size != n.chaptersFetched) {
                toc = api.toc(n.id)
                store.setToc(n.id, toc)
            }
            val plan = planCache(toc, store.cachedChapterIds(n.id), progress, pinned)
            if (plan.evict.isNotEmpty()) store.deleteChapters(plan.evict)
            for (f in plan.fetch) {
                val rows = api.chapters(n.id, f.after, f.count)
                store.putChapters(rows)
                downloaded += rows.size
            }
        }
    } catch (e: StorageFullException) {
        return SyncResult(downloaded, true, progressError)
    }
    return SyncResult(downloaded, false, progressError)
}

private const val WINDOW = 20

/**
 * One chapter for the reader: the phone's copy, else the server. The server pages by "after chapter X", so a
 * stored toc missing a chapter would point at the wrong spot: ask for a window, pick by id, refresh the toc once.
 */
suspend fun fetchChapter(api: ReaderApi, store: ReaderStore, novelId: Long, toc: List<TocEntry>, id: Long):
    Pair<StoredChapter?, List<TocEntry>> {
    store.getChapter(id)?.let { return it to toc }
    suspend fun tryWith(list: List<TocEntry>): StoredChapter? {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return null
        val found = api.chapters(novelId, if (i > 0) list[i - 1].id else null, WINDOW).find { it.id == id }
        found?.let { store.putChapters(listOf(it)) }
        return found
    }
    tryWith(toc)?.let { return it to toc }
    val fresh = api.toc(novelId)
    store.setToc(novelId, fresh)
    return tryWith(fresh) to fresh
}
