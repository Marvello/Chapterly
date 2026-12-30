package com.chapterly.app.net

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class AuthClientTest {
    private val server = MockWebServer()
    private var saved = emptySet<String>()
    private var signedOut = 0
    private lateinit var jar: PersistentCookieJar
    private lateinit var auth: AuthClient

    @Before
    fun setUp() {
        server.start()
        jar = PersistentCookieJar(load = { saved }, save = { saved = it })
        auth = AuthClient(server.url("/"), AuthClient.httpClient(jar) { signedOut++ })
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(body: String, vararg cookies: String) = MockResponse().setBody(body)
        .setHeader("content-type", "application/json").apply { cookies.forEach { addHeader("Set-Cookie", it) } }

    @Test
    fun passwordSignInPostsCsrfAndChecksSession() = runBlocking {
        server.enqueue(json("""{"csrfToken":"tok"}""", "authjs.csrf-token=tok|hash; Path=/; HttpOnly"))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/")
            .addHeader("Set-Cookie", "authjs.session-token=jwt; Path=/; HttpOnly; Max-Age=604800"))
        server.enqueue(json("""{"user":{"name":"Ann","email":"a@x.io","id":"1"},"expires":"2027-01-01"}"""))

        assertEquals(User("Ann", "a@x.io"), auth.signInPassword("a@x.io", "pw&="))

        server.takeRequest() // csrf
        val post = server.takeRequest()
        assertEquals("/api/auth/callback/credentials", post.path)
        val body = post.body.readUtf8()
        assertTrue(body, body.startsWith("csrfToken=tok&email=a%40x.io&password=pw%26%3D"))
        assertTrue(post.getHeader("Cookie")!!.contains("authjs.csrf-token=tok|hash"))
        assertEquals("authjs.session-token=jwt", server.takeRequest().getHeader("Cookie")!!.split("; ").last())
        // only the persistent session cookie survives a restart; the csrf session cookie does not
        assertEquals(1, saved.size)
        assertTrue(saved.single().contains("authjs.session-token=jwt"))
    }

    @Test
    fun failedSignInIsNull() = runBlocking {
        server.enqueue(json("""{"csrfToken":"tok"}"""))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/login?error=CredentialsSignin"))
        server.enqueue(json("null"))
        assertNull(auth.signInPassword("a@x.io", "wrong"))
    }

    @Test
    fun oidcKeepsStateInTheJarAndFinishesTheCallbackItself() = runBlocking {
        server.enqueue(json("""{"csrfToken":"tok"}""", "authjs.csrf-token=tok|hash; Path=/; HttpOnly"))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://idp.example/authorize?state=s")
            .addHeader("Set-Cookie", "authjs.state=st; Path=/; HttpOnly; Max-Age=900"))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/")
            .addHeader("Set-Cookie", "authjs.session-token=jwt; Path=/; HttpOnly; Max-Age=604800"))
        server.enqueue(json("""{"user":{"name":"Ann","email":"a@x.io"}}"""))

        assertEquals("https://idp.example/authorize?state=s".toHttpUrl(), auth.startOidc())
        assertEquals(User("Ann", "a@x.io"), auth.finishOidc(server.url("/api/auth/callback/oidc?code=c&state=s").toString()))

        server.takeRequest() // csrf
        assertEquals("/api/auth/signin/oidc", server.takeRequest().path)
        val callback = server.takeRequest()
        assertEquals("/api/auth/callback/oidc?code=c&state=s", callback.path)
        assertTrue(callback.getHeader("Cookie")!!.contains("authjs.state=st"))
    }

    @Test
    fun oidcRefusesAnyOtherReturnAddress() = runBlocking {
        for (url in listOf("https://evil.example/api/auth/callback/oidc?code=c", server.url("/api/auth/signout").toString(), "junk", null)) {
            assertNull(auth.finishOidc(url))
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun oidcStartWithoutAnIdpAddressFails() {
        server.enqueue(json("""{"csrfToken":"tok"}"""))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/login?error=Configuration"))
        assertThrows(IOException::class.java) { runBlocking { auth.startOidc() } }
    }

    @Test
    fun cookiesSurviveRestartAndExpiredSetCookieDeletes() {
        val url = server.url("/")
        jar.add(url, listOfNotNull(okhttp3.Cookie.parse(url, "authjs.session-token=jwt; Path=/; Max-Age=600")))
        val reloaded = PersistentCookieJar(load = { saved }, save = { saved = it })
        assertEquals(listOf("jwt"), reloaded.loadForRequest(url.resolve("/api/reader/library")!!).map { it.value })

        reloaded.add(url, listOfNotNull(okhttp3.Cookie.parse(url, "authjs.session-token=; Path=/; Max-Age=0")))
        assertTrue(reloaded.loadForRequest(url).isEmpty())
        assertTrue(saved.isEmpty())
    }

    @Test
    fun readerApi401SignsOut() {
        val http = AuthClient.httpClient(jar) { signedOut++ }
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(401))
        http.newCall(Request.Builder().url(server.url("/api/auth/session")).build()).execute().close()
        assertEquals(0, signedOut) // only reader API 401s mean the session is gone
        http.newCall(Request.Builder().url(server.url("/api/reader/library")).build()).execute().close()
        assertEquals(1, signedOut)
    }

    @Test
    fun parseBaseRequiresHttps() {
        assertEquals("https://read.example.com/".toHttpUrl(), AuthClient.parseBase(" read.example.com/ "))
        assertEquals("https://read.example.com/".toHttpUrl(), AuthClient.parseBase("https://read.example.com/x?y=1"))
        assertNull(AuthClient.parseBase("http://read.example.com"))
        assertNull(AuthClient.parseBase("not a url"))
    }
}
