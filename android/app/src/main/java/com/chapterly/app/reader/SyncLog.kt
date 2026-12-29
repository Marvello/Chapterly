package com.chapterly.app.reader

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import java.time.Instant

/** One finished full sync, for the Sync history screen. `problem` null = it went fine. */
@Serializable
data class SyncRun(val at: String, val background: Boolean, val downloaded: Int = 0, val problem: String? = null)

const val MAX_RUNS = 50

/** A full [syncOnce] that leaves a line in the sync history, whichever way it ends (except cancelled). */
suspend fun loggedSync(store: ReaderStore, api: ReaderApi, background: Boolean): SyncResult {
    suspend fun log(downloaded: Int, problem: String?) =
        store.logRun(SyncRun(Instant.now().toString(), background, downloaded, problem))
    val r = try {
        syncOnce(store, api)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log(0, when {
            e is AuthException -> "Signed out"
            unreachable(e) -> "Server unreachable"
            else -> "Failed: ${e.message ?: e.javaClass.simpleName}"
        })
        throw e
    }
    log(r.downloaded, when {
        r.storageFull -> "Phone storage is full"
        r.progressError != null -> "Progress not sent: ${r.progressError}"
        else -> null
    })
    return r
}

/** Novels on the Reading tab that gained chapters between two library snapshots, with how many. */
fun newChapters(before: List<LibraryNovel>, after: List<LibraryNovel>): List<Pair<LibraryNovel, Int>> {
    val had = before.associate { it.id to it.chaptersFetched }
    return readingList(after).unread.mapNotNull { n ->
        val gained = n.chaptersFetched - (had[n.id] ?: return@mapNotNull null)
        if (gained > 0) n to gained else null
    }
}
