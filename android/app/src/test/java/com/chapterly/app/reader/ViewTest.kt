package com.chapterly.app.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ViewTest {
    private fun n(id: Long, title: String? = "N$id") = LibraryNovel(id = id, tocUrl = "https://www.site.io/n/$id", title = title)
    private val now = Instant.parse("2026-12-21T12:00:00Z").toEpochMilli()

    @Test fun statusAndTitle() {
        assertEquals(Status.FETCHING_INFO, novelStatus(n(1, null)))
        assertEquals("www.site.io", displayTitle(n(1, null)))
        assertEquals(Status.PAUSED, novelStatus(n(1).copy(status = "paused", lastError = "x")))
        assertEquals(Status.CHECKING, novelStatus(n(1).copy(checkRequestedAt = "2026-12-21T00:00:00Z")))
        assertEquals(Status.CHECKING, novelStatus(n(1).copy(lastCheckedAt = "2026-12-21T02:00:00Z", checkFinishedAt = "2026-12-21T01:00:00Z")))
        assertEquals(Status.ERROR, novelStatus(n(1).copy(checkFinishedAt = "x", lastError = "boom")))
    }

    @Test fun readingListOrderAndShelfHiding() {
        val started = n(1).copy(progressChapterId = 1, progressIdx = 0)
        val rows = listOf(
            n(9), // not started
            started.copy(id = 2, unread = 3, readAt = "2026-10-01T00:00:00Z"),
            started.copy(id = 3, unread = 0, progressFraction = 1.0, readAt = "2026-12-04T00:00:00Z"), // caught up
            started.copy(id = 4, unread = 1, readAt = "2026-10-03T00:00:00Z"),
            started.copy(id = 5, unread = 0, progressFraction = 0.5, readAt = "2026-12-05T00:00:00Z"), // finishing the latest
            started.copy(id = 6, unread = 4, readAt = "2026-12-06T00:00:00Z", shelfHiddenReadAt = "2026-12-06T00:00:00Z"), // hidden
            started.copy(id = 7, unread = 0, progressFraction = 0.5, readAt = "2026-11-01T00:00:00Z"), // before the end signal: done
        )
        val l = readingList(rows)
        assertEquals(listOf(5L, 4L, 2L), l.unread.map { it.id })
        assertEquals(listOf(3L, 7L), l.caughtUp.map { it.id })
    }

    @Test fun numbers() {
        assertEquals(99, pct(999, 1000))
        assertEquals(0, pct(1, 0))
        assertEquals(0.25, readProgress(n(1).copy(chaptersFetched = 4, unread = 2, progressFraction = 0.0)), 1e-9)
        assertEquals(coverHueWeb("Hello 世界 📚"), coverHue("Hello 世界 📚"))
        assertEquals(Backlog(30, 25, 1), fetchBacklog(listOf(n(1).copy(chaptersTotal = 10, chaptersFetched = 10),
            n(2).copy(chaptersTotal = 20, chaptersFetched = 15, chaptersFailing = 1))))
    }

    /** The web formula, literally: h = (h*31 + codePoint) >>> 0 over code points. */
    private fun coverHueWeb(s: String): Int {
        var h = 0L
        s.codePoints().forEach { h = (h * 31 + it) % 4294967296L }
        return (h % 360).toInt()
    }

    @Test fun queryLibrarySortsFiltersSearches() {
        val rows = listOf(
            n(1, "beta").copy(chaptersNew = 0, author = "Zed", seriesStatus = "completed"),
            n(2, "Alpha").copy(chaptersNew = 2),
            n(3, "gamma").copy(status = "paused"),
        )
        assertEquals(listOf(2L, 1L, 3L), queryLibrary(rows, LibrarySort.NEW, LibraryFilter.ALL, "").map { it.id })
        assertEquals(listOf(2L, 1L, 3L), queryLibrary(rows, LibrarySort.TITLE, LibraryFilter.ALL, "").map { it.id })
        assertEquals(listOf(1L), queryLibrary(rows, LibrarySort.TITLE, LibraryFilter.ALL, "zed").map { it.id })
        assertEquals(listOf(1L), queryLibrary(rows, LibrarySort.TITLE, LibraryFilter.COMPLETED, "").map { it.id })
        assertEquals(listOf(3L), queryLibrary(rows, LibrarySort.TITLE, LibraryFilter.PAUSED, "").map { it.id })
    }

    @Test fun times() {
        assertEquals("never", relativeTime(null, now))
        assertEquals("just now", relativeTime("2026-12-21T11:59:30Z", now))
        assertEquals("5m ago", relativeTime("2026-12-21T11:55:00Z", now))
        assertEquals("in 3h", relativeTime("2026-12-21T15:00:00Z", now))
        assertEquals("2d ago", relativeTime("2026-12-19T11:00:00Z", now))
        assertTrue(workerDown(null, 1, now))
        assertFalse(workerDown("2026-12-21T11:55:00Z", 1, now))
        assertTrue(workerDown("2026-12-21T11:45:00Z", 1, now)) // > 10 min
        assertNull(nextCheckAt(n(1)))
        assertEquals("2026-12-22T00:00:00Z", nextCheckAt(n(1).copy(lastCheckedAt = "2026-12-21T00:00:00Z")))
        assertEquals("2026-12-21T03:00:00Z", nextCheckAt(n(1).copy(lastCheckedAt = "2026-12-21T00:00:00Z", nextRetryAt = "2026-12-21T03:00:00Z")))
        assertEquals("2026-12-28T00:00:00Z", nextCheckAt(n(1).copy(lastCheckedAt = "2026-12-21T00:00:00Z", seriesStatus = "dropped")))
    }

    @Test fun libraryRowsDecodeFromTheApi() {
        val json = """[{"id":3,"toc_url":"https://s/n","title":"T","status":"active","check_interval_min":720,"epub_enabled":0,
            "chapters_total":10,"chapters_fetched":8,"chapters_failing":1,"chapters_new":2,"unread":null,"progress_chapter_id":null,
            "series_status":"ongoing","series_status_manual":1,"created_at":"2026-01-01","extra_future_column":true}]"""
        val row = rowJson.decodeFromString<List<LibraryNovel>>(json).single()
        assertEquals(720, row.checkIntervalMin); assertEquals(0, row.epubEnabled); assertEquals(2, row.chaptersNew)
        assertEquals(row, rowJson.decodeFromString<List<LibraryNovel>>(rowJson.encodeToString(listOf(row))).single())
    }

    @Test fun readerLogic() {
        assertEquals("<p>a</p><p>c</p>", stripHidden("""<p>a</p><span style="color:red; display: none">wm</span><p>c</p>"""))
        assertEquals("<p>a</p>", stripHidden("""<p>a</p><p style="display:none">x <b>y</b></p>"""))
        assertEquals(0, paraFor(0.0, 10)); assertEquals(5, paraFor(0.55, 10)); assertEquals(9, paraFor(1.0, 10)); assertEquals(0, paraFor(0.5, 0))
        val top = ParaRef(7, 3, 2, 10)
        assertEquals(Position(1, 7, 3, 0.25), positionOf(1, top, top, 0.5, atEnd = false))
        assertEquals(Position(1, 9, 4, 1.0), positionOf(1, top, ParaRef(9, 4, 0, 0), 0.5, atEnd = true))
        assertNull(positionOf(1, null, null, 0.0, atEnd = false))
        // append: dropped when the list moved on; trims only what is above the screen
        assertEquals(listOf(1L, 2L), appendBlock(listOf(1L, 2L), 1, 3L, 5, emptySet()) { it })
        assertEquals(listOf(2L, 3L, 4L), appendBlock(listOf(1L, 2L, 3L), 3, 4L, 3, setOf(1L, 2L)) { it })
        assertEquals(listOf(1L, 2L, 3L, 4L), appendBlock(listOf(1L, 2L, 3L), 3, 4L, 3, emptySet()) { it })
    }
}
