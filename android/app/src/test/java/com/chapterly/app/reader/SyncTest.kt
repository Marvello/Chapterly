package com.chapterly.app.reader

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

// Same cases as web/lib/reader/sync.test.ts, plus the Android-only clean-version reset.
class SyncTest {
    private fun novel(id: Long, progress: Long? = null) = LibraryNovel(id = id, tocUrl = "", title = "N$id", chaptersFetched = 3, unread = 3,
        progressChapterId = progress, progressIdx = progress?.toInt(), progressFraction = progress?.let { 0.0 })
    private val toc = (1..3L).map { TocEntry(it, it.toInt(), "C$it") }
    private fun entry(chapterId: Long = 2, readAt: String = "2026-10-05T00:00:00.000Z") =
        OutboxEntry(Position(1, chapterId, chapterId.toInt(), 0.5), readAt, false, 42)

    open inner class FakeApi : ReaderApi {
        var tocCalls = 0
        var libraryCalls = 0
        var clean = 3
        override suspend fun library(): List<LibraryNovel> { libraryCalls++; return listOf(novel(1, progress = 1)) }
        override suspend fun toc(novelId: Long): List<TocEntry> { tocCalls++; return toc }
        override suspend fun chapters(novelId: Long, after: Long?, limit: Int) =
            toc.filter { after == null || it.id > after }.take(limit).map { StoredChapter(it.id, novelId, it.idx, it.title, "<p>${it.id}</p>") }
        override suspend fun putProgress(e: OutboxEntry) = ProgressResult(true, ReaderPosition(1, 3, 3, 0.1, "2026-10-05T01:00:00.000Z"))
        override suspend fun account() = Account(email = "a@x.io", cleanVersion = clean)
    }

    @Test fun flushAppliesPosition() = runBlocking {
        val store = MemoryStore().apply { library = listOf(novel(1)) }
        store.queue(entry())
        syncOnce(store, FakeApi(), flushOnly = true)
        assertTrue(store.outbox.isEmpty())
        assertEquals(3L, store.library!![0].progressChapterId)
    }

    @Test fun keepsAnEntryQueuedDuringTheFlush() = runBlocking {
        val store = MemoryStore()
        store.queue(entry())
        syncOnce(store, object : FakeApi() {
            override suspend fun putProgress(e: OutboxEntry): ProgressResult {
                store.queue(entry(3, "2026-10-05T00:00:09.000Z"))
                return ProgressResult(true, null)
            }
        }, flushOnly = true)
        assertEquals(3L, store.outbox[1]!!.pos.chapterId)
    }

    @Test fun badRequestDropsTheEntryAndCarriesOn() = runBlocking {
        val store = MemoryStore()
        store.queue(entry())
        val api = object : FakeApi() { override suspend fun putProgress(e: OutboxEntry): ProgressResult = throw BadRequestException("bad progress") }
        syncOnce(store, api)
        assertTrue(store.outbox.isEmpty())
        assertEquals(1, api.libraryCalls)
    }

    @Test fun otherFailureKeepsTheEntryAndReportsIt() = runBlocking {
        val store = MemoryStore()
        store.queue(entry())
        val api = object : FakeApi() { override suspend fun putProgress(e: OutboxEntry): ProgressResult = throw HttpException(403, "HTTP 403") }
        val r = syncOnce(store, api)
        assertEquals(1, store.outbox.size)
        assertEquals(SyncResult(3, false, "HTTP 403"), r)
    }

    @Test fun signedOutPropagatesAndKeepsTheOutbox() = runBlocking {
        val store = MemoryStore()
        store.queue(entry())
        try {
            syncOnce(store, object : FakeApi() { override suspend fun putProgress(e: OutboxEntry): ProgressResult = throw AuthException() })
            fail("expected AuthException")
        } catch (_: AuthException) { }
        assertEquals(1, store.outbox.size)
    }

    @Test fun downloadsThePlanAndForgetsDeletedNovels() = runBlocking {
        val store = MemoryStore().apply { library = listOf(novel(1), novel(9)); clean = 3 }
        store.putChapters(listOf(StoredChapter(90, 9, 1, null, "")))
        store.setPin(9, true)
        assertEquals(SyncResult(3, false, null), syncOnce(store, FakeApi()))
        assertEquals(setOf(1L, 2L, 3L), store.chapters.keys)
        assertTrue(store.pins.isEmpty())
        assertEquals(listOf(1L), store.library!!.map { it.id })
        assertEquals("a@x.io", store.account!!.email)
    }

    @Test fun reusesAMatchingTocAndRefetchesAShortOne() = runBlocking {
        val store = MemoryStore().apply { library = listOf(novel(1)); clean = 3 }
        store.setToc(1, toc)
        val api = FakeApi()
        assertEquals(3, syncOnce(store, api).downloaded)
        assertEquals(0, api.tocCalls)

        val stale = MemoryStore().apply { library = listOf(novel(1)) }
        stale.setToc(1, toc.take(2))
        val api2 = FakeApi()
        syncOnce(stale, api2)
        assertEquals(1, api2.tocCalls)
        assertEquals(toc, stale.tocs[1])
    }

    @Test fun storageFullStopsAndReports() = runBlocking {
        val store = object : MemoryStore() { override suspend fun putChapters(list: List<StoredChapter>) = throw StorageFullException() }
        assertEquals(SyncResult(0, true, null), syncOnce(store, FakeApi()))
    }

    @Test fun newServerCleanVersionDropsCachedChapters() = runBlocking {
        val store = MemoryStore().apply { clean = 2 }
        store.putChapters(listOf(StoredChapter(50, 7, 1, null, "old")))
        syncOnce(store, FakeApi())
        assertEquals(3, store.clean)
        assertTrue(50L !in store.chapters) // re-cleaned copies come down instead
    }

    @Test fun fetchChapterRefreshesAStaleTocOnce() = runBlocking {
        val store = MemoryStore()
        val api = FakeApi()
        val (ch, fresh) = fetchChapter(api, store, 1, toc.take(1), 3)
        assertEquals(3L, ch!!.id)
        assertEquals(toc, fresh)
        assertEquals(ch, store.chapters[3])
        assertEquals(ch to toc, fetchChapter(api, store, 1, toc, 3)) // now from the phone
        assertEquals(1, api.tocCalls)
    }

    @Test fun unreachableMeansNoAnswerOrAGateway() {
        assertTrue(unreachable(IOException("timeout")))
        assertTrue(unreachable(HttpException(530, "x")))
        assertEquals(false, unreachable(HttpException(500, "x")))
        assertEquals(false, unreachable(AuthException()))
    }

    @Test fun unstampedProgressWaitsThenIsStampedAndSent() = runBlocking {
        val store = MemoryStore().apply { clean = 3 }
        store.queue(entry().copy(uid = null)) // queued before the first library call set the uid cookie
        val sent = mutableListOf<OutboxEntry>()
        val api = object : FakeApi() { override suspend fun putProgress(e: OutboxEntry): ProgressResult { sent += e; return ProgressResult(true, null) } }
        syncOnce(store, api, flushOnly = true)
        assertTrue(sent.isEmpty()) // the server would 400 (and we'd drop) it
        assertEquals(1, store.outbox.size)

        var uid: Long? = null
        val session = Session(store, api, CoroutineScope(Dispatchers.Default), uid = { uid }, onSignedOut = { })
        uid = 42
        session.syncNow()
        assertEquals(listOf(42L), sent.map { it.uid })
        assertTrue(store.outbox.isEmpty())
        session.close()
    }

    @Test fun aSyncAskedForDuringSyncNowStillRuns() = runBlocking {
        val store = MemoryStore().apply { clean = 3 }
        lateinit var session: Session
        var libraryCalls = 0
        val api = object : FakeApi() {
            override suspend fun library(): List<LibraryNovel> {
                if (++libraryCalls == 1) { store.queue(entry()); session.sync(flushOnly = true) } // e.g. the reader closing
                return super.library()
            }
        }
        session = Session(store, api, CoroutineScope(Dispatchers.Default), uid = { 42 }, onSignedOut = { })
        session.syncNow()
        assertTrue("the follow-up flush ran inside syncNow", store.outbox.isEmpty())
        session.close()
    }

    @Test fun failingChaptersKeepTheirRetryTime() {
        val p = apiJson.decodeFromString<Problems>("""{"maxAttempts":5,"failing":[{"id":5,"idx":4,"title":null,"url":"u","error":"timeout","attempts":2,"retry_at":"2026-12-21T00:00:00Z"}]}""")
        assertEquals("2026-12-21T00:00:00Z", p.failing.single().retryAt)
    }

    @Test fun loggedSyncRecordsHowItEnded() = runBlocking {
        val store = MemoryStore()
        loggedSync(store, FakeApi(), background = true)
        val down = object : FakeApi() { override suspend fun library(): List<LibraryNovel> = throw IOException("no route") }
        try { loggedSync(store, down, background = false); fail("expected IOException") } catch (_: IOException) { }
        assertEquals(listOf(0 to "Server unreachable", 3 to null), store.history.map { it.downloaded to it.problem })
        assertEquals(listOf(false, true), store.history.map { it.background })
    }

    @Test fun newChaptersOnlyForNovelsBeingRead() {
        val started = novel(1, progress = 1).copy(unread = 2)
        val before = listOf(started, novel(2), novel(3, progress = 1), novel(4, progress = 1))
        val after = listOf(
            started.copy(chaptersFetched = 5),
            novel(2).copy(chaptersFetched = 9), // never opened
            novel(3, progress = 1), // nothing new
            novel(4, progress = 1).copy(chaptersFetched = 9, readAt = "x", shelfHiddenReadAt = "x"), // removed from Reading
            novel(5, progress = 1), // not here before: started on another device
        )
        // readAt null = shelfHiddenReadAt null would count as hidden, so the started ones carry a date.
        fun dated(l: List<LibraryNovel>) = l.map { if (it.readAt == null && it.progressChapterId != null) it.copy(readAt = "2026-12-01T00:00:00Z") else it }
        assertEquals(listOf(1L to 2), newChapters(dated(before), dated(after)).map { it.first.id to it.second })
    }
}
