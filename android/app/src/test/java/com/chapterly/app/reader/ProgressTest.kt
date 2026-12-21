package com.chapterly.app.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

// Same cases as web/lib/reader/progress.test.ts + plan.test.ts: the two ports must agree.
class ProgressTest {
    private fun p(chapterId: Long, idx: Int, fraction: Double = 0.0) = Position(1, chapterId, idx, fraction)
    private fun e(pos: Position, force: Boolean = false, readAt: String = "2026-10-05T00:00:00.000Z") = OutboxEntry(pos, readAt, force, 42)
    private val toc300 = (1..300L).map { TocEntry(it, it.toInt(), null) }
    private fun at(id: Long) = p(id, id.toInt())
    private fun range(a: Long, b: Long) = (a..b).toSet()

    @Test fun compareOrdersByIdxIdFraction() {
        assertTrue(compare(p(9, 1), p(2, 2)) < 0)
        assertTrue(compare(p(3, 2), p(2, 2)) > 0)
        assertTrue(compare(p(2, 2, 0.4), p(2, 2, 0.6)) < 0)
        assertEquals(0, compare(p(2, 2, 0.5), p(2, 2, 0.5)))
    }

    @Test fun withPendingAppliesUnsentProgress() {
        val toc = (1..5L).map { TocEntry(it, it.toInt(), null) }
        val n = LibraryNovel(id = 1, tocUrl = "u", title = "T", chaptersFetched = 5, unread = 3, progressChapterId = 2, progressIdx = 2,
            progressFraction = 0.5, readAt = "2026-10-01T00:00:00.000Z")
        assertSame(n, withPending(n, null, toc))
        assertSame(n, withPending(n, e(p(1, 1)), toc)) // behind the server's: ignored
        withPending(n, e(p(4, 4, 0.2)), toc).let {
            assertEquals(4L, it.progressChapterId); assertEquals(0.2, it.progressFraction!!, 0.0); assertEquals(1, it.unread)
            assertEquals("2026-10-05T00:00:00.000Z", it.readAt)
        }
        assertEquals(0, withPending(n, e(p(5, 5, 1.0)), toc).unread)
        assertEquals(4, withPending(n, e(p(1, 1), true), toc).unread) // confirmed move back
        assertEquals(3, withPending(n, e(p(4, 4)), null).unread) // no toc here: count kept
        assertEquals(4, withPending(n.copy(progressChapterId = null, progressIdx = null, unread = null), e(p(1, 1)), toc).unread)
    }

    @Test fun savedProgressAndMerge() {
        assertNull(savedProgress(null, null))
        assertEquals(5L, savedProgress(p(1, 1), e(p(5, 5)))!!.chapterId)
        assertEquals(5L, savedProgress(p(5, 5), e(p(1, 1)))!!.chapterId)
        assertEquals(1L, savedProgress(p(5, 5), e(p(1, 1), true))!!.chapterId)
        assertTrue(mergeOutbox(e(p(1, 1), true), e(p(2, 2))).force)
        assertEquals(false, mergeOutbox(null, e(p(2, 2))).force)
    }

    @Test fun decideAndChapterState() {
        assertEquals(Decision.SAVE, decide(p(1, 1), null))
        assertEquals(Decision.SAVE, decide(p(2, 2), p(1, 1)))
        assertEquals(Decision.BEHIND, decide(p(1, 1), p(2, 2)))
        assertEquals(Decision.SAME, decide(p(2, 2, 0.3), p(2, 2, 0.3)))
        assertEquals(Decision.SAME, decide(p(2, 2, 0.1), p(2, 2, 0.3))) // re-reading inside the saved chapter
        val saved = p(5, 2)
        assertEquals(ChapterState.READ, chapterState(TocEntry(4, 2), saved))
        assertEquals(ChapterState.CURRENT, chapterState(TocEntry(5, 2), saved))
        assertEquals(ChapterState.UNREAD, chapterState(TocEntry(6, 2), saved))
        assertEquals(ChapterState.UNREAD, chapterState(TocEntry(1, 1), null))
    }

    @Test fun offlineCountAgreesWithPlan() {
        assertEquals(Count(0, 0), offlineCount(toc300, range(1, 5), null, false))
        assertEquals(Count(51, 20), offlineCount(toc300, range(90, 119), at(100), false))
        assertEquals(Count(11, 11), offlineCount(toc300, range(1, 300), at(290), false))
        assertEquals(Count(300, 30), offlineCount(toc300, range(1, 30), null, true))
        val plan = planCache(toc300, range(110, 119), at(100), false)
        val c = offlineCount(toc300, range(110, 119), at(100), false)
        assertEquals(c.wanted - c.have, plan.fetch.sumOf { it.count })
    }

    @Test fun planCacheCases() {
        assertEquals(CachePlan(emptyList(), emptyList()), planCache(toc300, range(1, 5), null, false))
        assertEquals(listOf(Fetch(99, 51)), planCache(toc300, emptySet(), at(100), false).fetch)
        assertEquals(listOf(Fetch(99, 10), Fetch(119, 31)), planCache(toc300, range(110, 119), at(100), false).fetch)
        assertEquals(range(1, 79).toList(), planCache(toc300, range(1, 100), at(100), false).evict)
        assertEquals(listOf(Fetch(null, 200), Fetch(200, 100)), planCache(toc300, emptySet(), null, true).fetch)
        assertEquals(listOf(Fetch(99, 200), Fetch(299, 1)), planCache(toc300, emptySet(), at(100), true).fetch)
        assertEquals(listOf(Fetch(null, 51)), planCache(toc300, emptySet(), at(999), false).fetch)
    }
}
