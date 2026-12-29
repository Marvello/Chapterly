package com.chapterly.app.data

import com.chapterly.app.reader.MAX_RUNS
import com.chapterly.app.reader.SyncRun
import androidx.test.core.app.ApplicationProvider
import com.chapterly.app.reader.Account
import com.chapterly.app.reader.LibraryNovel
import com.chapterly.app.reader.OutboxEntry
import com.chapterly.app.reader.Position
import com.chapterly.app.reader.ReaderPosition
import com.chapterly.app.reader.StoredChapter
import com.chapterly.app.reader.TocEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SqliteStoreTest {
    private val store = SqliteStore(ApplicationProvider.getApplicationContext())
    private fun entry(ch: Long, force: Boolean = false, readAt: String = "2026-12-21T00:00:0${ch}Z") =
        OutboxEntry(Position(1, ch, ch.toInt(), 0.5), readAt, force, 42)

    @Test fun roundTripsEverything() = runBlocking {
        assertNull(store.getLibrary())
        val n = LibraryNovel(id = 1, tocUrl = "u", title = "T", chaptersFetched = 2, progressChapterId = 1, progressIdx = 0)
        store.setLibrary(listOf(n))
        store.applyPosition(ReaderPosition(1, 2, 1, 0.3, "2026-12-21T01:00:00Z"))
        assertEquals(n.copy(progressChapterId = 2, progressIdx = 1, progressFraction = 0.3, readAt = "2026-12-21T01:00:00Z"), store.getLibrary()!!.single())

        store.setToc(1, listOf(TocEntry(1, 0, null), TocEntry(2, 1, "Two")))
        assertEquals("Two", store.getToc(1)!![1].title)
        store.putChapters(listOf(StoredChapter(1, 1, 0, null, "<p>a</p>"), StoredChapter(2, 1, 1, "Two", "<p>b</p>")))
        assertEquals(setOf(1L, 2L), store.cachedChapterIds(1))
        assertEquals("<p>b</p>", store.getChapter(2)!!.html)
        store.deleteChapters(listOf(1))
        assertEquals(setOf(2L), store.cachedChapterIds(1))

        store.queue(entry(1, force = true))
        store.queue(entry(2))
        assertEquals(entry(2).copy(force = true), store.getOutbox(1)) // merged, force kept
        store.clearOutbox(1, "stale")
        assertEquals(1, store.outbox().size) // only the entry that was sent is cleared
        store.clearOutbox(1, entry(2).readAt)
        assertTrue(store.outbox().isEmpty())

        store.setPin(1, true)
        assertEquals(setOf(1L), store.pins())
        store.setAccount(Account(email = "a@x.io", cleanVersion = 3))
        assertEquals("a@x.io", store.getAccount()!!.email)

        store.resetChapters(4)
        assertEquals(4, store.cleanVersion())
        assertTrue(store.cachedChapterIds(1).isEmpty())

        store.putChapters(listOf(StoredChapter(5, 1, 4, null, "x")))
        store.queue(entry(3))
        store.deleteNovel(1)
        assertTrue(store.cachedChapterIds(1).isEmpty() && store.pins().isEmpty() && store.outbox().isEmpty())
        assertNull(store.getToc(1))

        store.wipe() // sign-out: nothing survives, and the store works again afterwards
        assertNull(store.getLibrary())
        assertNull(store.getAccount())
        store.setPin(7, true)
        assertEquals(setOf(7L), store.pins())
    }

    @Test fun syncHistoryIsCappedAndGoesWithTheWipe() = runBlocking {
        store.wipe()
        repeat(MAX_RUNS + 5) { store.logRun(SyncRun("t$it", background = false, downloaded = it)) }
        assertEquals(MAX_RUNS, store.runs().size)
        assertEquals("t${MAX_RUNS + 4}", store.runs().first().at)
        store.wipe()
        assertTrue(store.runs().isEmpty())
    }
}
