package com.chapterly.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import com.chapterly.app.net.HttpReaderApi
import com.chapterly.app.reader.LibraryNovel
import com.chapterly.app.reader.MemoryStore
import com.chapterly.app.reader.Session
import com.chapterly.app.reader.StoredChapter
import com.chapterly.app.reader.TocEntry
import com.chapterly.app.ui.ChapterlyTheme
import com.chapterly.app.ui.DevicePrefs
import com.chapterly.app.ui.Env
import com.chapterly.app.ui.Nav
import com.chapterly.app.ui.Route
import com.chapterly.app.ui.Shell
import com.chapterly.app.ui.Tab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** Screens on a 360 dp phone: nothing squeezed to one letter per line, and the reader opens with its bar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text widths; the default mode makes every letter 1 px
class NarrowScreenTest {
    @get:Rule val compose = createComposeRule()
    private val server = MockWebServer() // never answers: the app keeps showing the stored library as online
    private lateinit var env: Env

    @Before fun show() {
        server.start()
        val store = MemoryStore()
        runBlocking {
            store.setLibrary(listOf(LibraryNovel(id = 1, tocUrl = "", title = "A Long Road", chaptersTotal = 1463, chaptersFetched = 40,
                chaptersFailing = 3, seriesStatus = "completed", unread = 1123, progressChapterId = 20, progressIdx = 20,
                progressFraction = 0.5, readAt = "2026-12-01T00:00:00Z"),
                LibraryNovel(id = 2, tocUrl = "", title = "Not Started", chaptersTotal = 5, chaptersFetched = 5))) // opens at its top
            store.setToc(2, List(5) { TocEntry(100L + it, it) })
            store.setToc(1, List(40) { TocEntry(it.toLong(), it) })
            store.putChapters((19..23).map { c -> StoredChapter(c.toLong(), 1, c, null, (0..40).joinToString("") { "<p>Para $it of $c</p>" }) })
        }
        val http = OkHttpClient.Builder().readTimeout(Duration.ZERO).build()
        val api = HttpReaderApi(server.url("/"), http)
        val prefs = DevicePrefs(ApplicationProvider.getApplicationContext<android.app.Application>().getSharedPreferences("narrow", 0))
        env = Env(Session(store, api, CoroutineScope(Dispatchers.Main), { 1L }, {}), api, prefs, Nav()) { }
        compose.setContent { ChapterlyTheme { Shell(env) } }
    }

    @After fun stop() { env.session.close(); server.shutdown() }

    @Test fun libraryRowStatsWrapAsWholeWords() {
        compose.runOnIdle { env.prefs.updateLibraryView("list"); env.nav.tab(Tab.LIBRARY) }
        // The row is one merged node: its height gives the squeeze away.
        val h = compose.onNodeWithText("3 failing", substring = true).getUnclippedBoundsInRoot().height
        assertTrue("row height $h", h < 200.dp)
        compose.onNodeWithText("completed", substring = true).assertIsDisplayed()
    }

    @Test fun novelButtonsWrap() {
        compose.runOnIdle { env.nav.push(Route.Novel(2)) }
        val h = compose.onNodeWithText("Manage", substring = true).getUnclippedBoundsInRoot().height
        assertTrue("button height $h", h < 56.dp)
    }

    @Test fun readerOpensMidNovelWithItsBarAndHidesItOnScroll() {
        compose.runOnIdle { env.nav.push(Route.Reader(1, 20)) }
        compose.waitUntil(10_000) { runCatching { compose.onNodeWithText("Para 20 of 20").assertIsDisplayed() }.isSuccess }
        compose.onNodeWithContentDescription("Back to chapters").assertIsDisplayed()
        compose.onNodeWithText("Para 20 of 20").performTouchInput { swipeUp(startY = 0f, endY = -600f) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Back to chapters").assertDoesNotExist()
    }
}
