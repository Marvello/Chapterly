package com.chapterly.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.chapterly.app.data.SqliteStore
import com.chapterly.app.net.AuthClient
import com.chapterly.app.net.HttpReaderApi
import com.chapterly.app.net.PersistentCookieJar
import com.chapterly.app.reader.AuthException
import com.chapterly.app.reader.BadRequestException
import com.chapterly.app.reader.Position
import com.chapterly.app.reader.ReaderPosition
import com.chapterly.app.reader.Session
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
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Against a live Chapterly web server seeded with two novels ("Long Road": 30 chapters, last 2 failing; "Short Story": 5)
 * and user t@x.io, freshly seeded per run (android/README.md). Run: CHAPTERLY_E2E_URL=http://localhost:3911/ ./gradlew testProductionDebugUnitTest --tests '*E2eTest*'.
 * The server's AUTH_URL must be that same origin (CSRF). Skipped without the variable.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class E2eTest {
    @get:Rule val compose = createComposeRule()
    private val base = System.getenv("CHAPTERLY_E2E_URL").orEmpty()
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private var signedOut = 0
    private lateinit var jar: PersistentCookieJar
    private lateinit var auth: AuthClient
    private lateinit var store: SqliteStore
    private lateinit var api: HttpReaderApi

    @Before fun signIn() = runBlocking {
        assumeTrue("set CHAPTERLY_E2E_URL", base.isNotEmpty())
        var saved = emptySet<String>()
        jar = PersistentCookieJar({ saved }, { saved = it })
        val http = AuthClient.httpClient(jar) { signedOut++ }
        auth = AuthClient(base.toHttpUrl(), http) // http: local test server (the app itself only accepts https)
        assertNotNull(auth.signInPassword("t@x.io", "Testpass-123!x"))
        store = SqliteStore(ctx).also { it.wipe() }
        api = HttpReaderApi(auth.base, http)
    }

    private fun session(scope: CoroutineScope) = Session(store, api, scope, uid = { auth.uid(jar) }, onSignedOut = { signedOut++ })

    @Test fun syncProgressAndManage() = runBlocking {
        val s = session(CoroutineScope(Dispatchers.Default)) // not runBlocking's scope: it would wait on the session's job
        s.syncNow()
        val lib = store.getLibrary()!!
        assertEquals(listOf("Long Road", "Short Story"), lib.mapNotNull { it.title }.sorted())
        assertEquals("t@x.io", store.getAccount()!!.email)
        assertNotNull("library sets the uid cookie", auth.uid(jar))
        val long = lib.first { it.title == "Long Road" }
        assertEquals(28, long.chaptersFetched)
        assertTrue("not started → nothing downloaded", store.cachedChapterIds(long.id).isEmpty())

        // Read: progress goes up with the CSRF Origin + uid, comes back applied, and the plan downloads from there.
        val toc = api.toc(long.id)
        s.queue(Position(long.id, toc[2].id, toc[2].idx, 0.4), force = false)
        s.syncNow()
        val after = store.getLibrary()!!.first { it.id == long.id }
        assertEquals(toc[2].id, after.progressChapterId)
        assertEquals(25, after.unread)
        assertTrue(store.outbox().isEmpty())
        assertEquals(26, store.cachedChapterIds(long.id).size) // idx 2..27
        assertTrue(store.getChapter(toc[2].id)!!.html.contains("Para 0 of 2"))

        // A move back without force is refused by the server (forward-only); with force it sticks.
        s.queue(Position(long.id, toc[0].id, toc[0].idx, 0.0), force = true)
        s.syncNow()
        assertEquals(toc[0].id, store.getLibrary()!!.first { it.id == long.id }.progressChapterId)

        // Manage actions, each checked through the library the app syncs.
        suspend fun row() = store.getLibrary()!!.first { it.id == long.id }
        api.novelAction(long.id, "pause"); s.syncNow(); assertEquals("paused", row().status)
        api.novelAction(long.id, "resume"); s.syncNow(); assertEquals("active", row().status)
        api.novelAction(long.id, "interval", JsonPrimitive(720)); s.syncNow(); assertEquals(720, row().checkIntervalMin)
        api.novelAction(long.id, "epub", JsonPrimitive(false)); s.syncNow(); assertEquals(0, row().epubEnabled)
        api.novelAction(long.id, "series", JsonPrimitive("dropped")); s.syncNow(); assertEquals("dropped", row().seriesStatus)
        api.novelAction(long.id, "check"); s.syncNow(); assertNotNull(row().checkRequestedAt)
        api.novelAction(long.id, "hide"); s.syncNow(); assertEquals(row().readAt, row().shelfHiddenReadAt)
        assertEquals(2, api.problems(long.id).failing.size)
        api.novelAction(long.id, "retry")
        api.checkAll()
        try { api.novelAction(long.id, "interval", JsonPrimitive(5)); fail() } catch (_: BadRequestException) { }

        val added = api.addNovel("https://www.site.io/new-one/")
        assertEquals(added, api.addNovel("http://site.io/new-one")) // same novel: www., scheme, slash ignored
        try { api.addNovel("https://elsewhere.io/x"); fail() } catch (e: BadRequestException) { assertTrue(e.message!!.contains("isn't a supported site")) }
        api.deleteNovel(added)
        s.syncNow()
        assertEquals(2, store.getLibrary()!!.size)

        // Sign out: the server forgets the session; the next reader call is a 401.
        auth.signOut()
        jar.clear()
        try { api.library(); fail() } catch (_: AuthException) { }
        assertEquals(1, signedOut) // the interceptor saw the reader 401
    }

    @Test fun screensRenderFromTheSyncedLibrary() {
        val s = session(CoroutineScope(Dispatchers.Main))
        runBlocking { s.syncNow() }
        val env = Env(s, api, DevicePrefs(ctx.getSharedPreferences("e2e", 0)), Nav()) { }
        compose.setContent { ChapterlyTheme { Shell(env) } }
        compose.onNodeWithText("Library").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Short Story").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Short Story").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Start reading").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Start reading").assertIsDisplayed().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Para 0 of 0. italic text.").fetchSemanticsNodes().isNotEmpty() }
        assertTrue("hidden watermark stays hidden", compose.onAllNodesWithText("WATERMARK", substring = true).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithContentDescription("Reading settings").assertExists()
        compose.onNodeWithText("Account").assertDoesNotExist() // tabs hidden in the reader

        // A notification for another novel while reading: its reader opens, with none of the first one's state.
        val long = runBlocking { store.getLibrary()!!.first { it.title == "Long Road" } }
        runBlocking {
            val toc = api.toc(long.id)
            store.applyPosition(ReaderPosition(long.id, toc[4].id, toc[4].idx, 0.0, "2026-12-01T00:00:00Z")) // on the phone only: the server is shared with the other test
        }
        compose.runOnIdle { runBlocking { env.open(OpenTarget(long.id, read = true)) } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Para 0 of 4", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { runBlocking { env.open(OpenTarget(999, read = true)) } } // not in this library: ignored
        compose.runOnIdle { assertEquals(long.id, (env.nav.top as Route.Reader).novelId) }

        compose.runOnIdle { env.nav.tab(Tab.ACCOUNT) }
        compose.onNodeWithText("Sync history").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("in the app", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }
}
