package com.chapterly.app.net

import com.chapterly.app.reader.AuthException
import com.chapterly.app.reader.BadRequestException
import com.chapterly.app.reader.HttpException
import com.chapterly.app.reader.OutboxEntry
import com.chapterly.app.reader.Position
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class HttpReaderApiTest {
    private val server = MockWebServer().apply { start() }
    private val api = HttpReaderApi(server.url("/"), OkHttpClient())
    private val origin = server.url("/").toString().trimEnd('/')

    @After fun tearDown() = server.shutdown()

    @Test fun progressIsAJsonPutFromTheAppOrigin() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"saved":true,"position":{"novelId":1,"chapterId":2,"idx":2,"fraction":0.5,"readAt":"2026-12-21T00:00:00Z"}}"""))
        val r = api.putProgress(OutboxEntry(Position(1, 2, 2, 0.5), "2026-12-21T00:00:00Z", true, 42))
        assertEquals(2L, r.position!!.chapterId)
        val req = server.takeRequest()
        assertEquals("PUT", req.method)
        assertEquals("/api/reader/progress", req.path)
        assertEquals(origin, req.getHeader("Origin")) // CSRF: the server compares it with AUTH_URL
        assertEquals("application/json; charset=utf-8", req.getHeader("Content-Type"))
        assertEquals("""{"novelId":1,"chapterId":2,"fraction":0.5,"readAt":"2026-12-21T00:00:00Z","force":true,"uid":42}""", req.body.readUtf8())
    }

    @Test fun getsSendNoOriginAndPageChapters() = runBlocking {
        server.enqueue(MockResponse().setBody("""[{"id":5,"novelId":1,"idx":4,"title":null,"html":"<p>x</p>"}]"""))
        assertEquals(5L, api.chapters(1, 4, 20).single().id)
        val req = server.takeRequest()
        assertEquals("/api/reader/novels/1/chapters?after=4&limit=20", req.path)
        assertNull(req.getHeader("Origin"))
    }

    @Test fun statusCodesMapToErrors() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"example.io isn't a supported site (no WebToEpub parser)."}"""))
        server.enqueue(MockResponse().setResponseCode(530))
        try { api.library(); fail() } catch (_: AuthException) { }
        try { api.addNovel("https://example.io/n"); fail() } catch (e: BadRequestException) {
            assertEquals("example.io isn't a supported site (no WebToEpub parser).", e.message)
        }
        try { api.toc(1); fail() } catch (e: HttpException) { assertEquals(530, e.code) }
    }

    @Test fun manageCallsSendJsonBodies() = runBlocking {
        repeat(3) { server.enqueue(MockResponse().setBody("""{"ok":true}""")) }
        api.novelAction(3, "interval", JsonPrimitive(720))
        api.deleteNovel(3)
        api.checkAll()
        server.takeRequest().let { assertEquals("POST", it.method); assertEquals("""{"action":"interval","value":720}""", it.body.readUtf8()) }
        server.takeRequest().let { assertEquals("DELETE", it.method); assertEquals("{}", it.body.readUtf8()); assertEquals(origin, it.getHeader("Origin")) }
        server.takeRequest().let { assertEquals("/api/reader/check-all", it.path) }
    }
}
