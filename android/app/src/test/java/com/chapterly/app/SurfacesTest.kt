package com.chapterly.app

import android.app.NotificationManager
import android.content.Intent
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.chapterly.app.reader.LibraryNovel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the app shows outside itself: the widget and the notifications, and where a tap leads. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SurfacesTest {
    private val ctx = ApplicationProvider.getApplicationContext<ChapterlyApp>()
    private fun novel(id: Long, title: String) = LibraryNovel(id = id, tocUrl = "", title = title, chaptersFetched = 10, unread = 4,
        progressChapterId = 6, progressIdx = 5, progressFraction = 0.2, readAt = "2026-12-01T00:00:00Z")

    private fun widget(): Pair<String, String> = runBlocking {
        val v = ContinueWidget.build(ctx).apply(ctx, FrameLayout(ctx))
        v.findViewById<TextView>(R.id.widget_title).text.toString() to v.findViewById<TextView>(R.id.widget_status).text.toString()
    }

    @Test fun widgetShowsTheNovelBeingRead() = runBlocking {
        ctx.store.wipe()
        assertEquals("Nothing in progress" to "Tap to pick a novel", widget())
        ctx.store.setLibrary(listOf(novel(1, "Long Road")))
        assertEquals("Long Road" to "Chapter 6 of 10 · 4 unread", widget())
    }

    @Test fun notificationOpensItsNovel() {
        val nm = shadowOf(ctx.getSystemService(NotificationManager::class.java))
        Notifications.newChapters(ctx, emptyList())
        assertTrue(nm.allNotifications.isEmpty())
        Notifications.newChapters(ctx, listOf(novel(7, "Long Road") to 1))
        val n = nm.allNotifications.single()
        assertEquals("Long Road", shadowOf(n).contentTitle)
        assertEquals("1 new chapter", shadowOf(n).contentText)
        assertEquals(OpenTarget(7, read = false), OpenTarget.from(shadowOf(n.contentIntent).savedIntent))
        Notifications.newChapters(ctx, listOf(novel(7, "A") to 1, novel(8, "B") to 2))
        assertEquals("3 new chapters", shadowOf(nm.allNotifications.single()).contentTitle)
        assertNull(OpenTarget.from(Intent()))
    }
}
