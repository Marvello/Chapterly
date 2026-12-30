package com.chapterly.app.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

@Serializable
data class AuthConfig(val passwordLogin: Boolean, val oidcName: String? = null)

@Serializable
data class User(val name: String? = null, val email: String? = null)

/**
 * Talks to the Chapterly web server's Auth.js endpoints the way next-auth/react does in
 * web/components/LoginForm.tsx. Success is never inferred from a status code or cookie name:
 * after any sign-in step we ask GET /api/auth/session whether a user is signed in.
 */
class AuthClient(val base: HttpUrl, private val http: OkHttpClient) {
    @Serializable private data class Session(val user: User? = null)
    @Serializable private data class Csrf(val csrfToken: String)

    private val json = Json { ignoreUnknownKeys = true }

    /** True when [base] answers like a Chapterly server (`GET /api/health` → "ok"). */
    suspend fun health(): Boolean = call(get("/api/health")) { it.isSuccessful && it.body.string().trim() == "ok" }

    suspend fun config(): AuthConfig = call(get("/api/auth/config")) { json.decodeFromString(it.ok().body.string()) }

    /** Fetches a csrf token; the matching csrf cookie lands in the cookie jar. */
    suspend fun csrf(): String = call(get("/api/auth/csrf")) { json.decodeFromString<Csrf>(it.ok().body.string()).csrfToken }

    /** The signed-in user, or null. Also refreshes the session cookie's expiry (Auth.js rolls it). */
    suspend fun session(): User? = call(get("/api/auth/session")) {
        json.decodeFromString<Session?>(it.ok().body.string())?.user
    }

    /** Credentials sign-in. Returns the user, or null for any failure (one message for all, security.md #5). */
    suspend fun signInPassword(email: String, password: String): User? {
        val form = FormBody.Builder()
            .add("csrfToken", csrf())
            .add("email", email)
            .add("password", password)
            .add("callbackUrl", base.toString())
            .build()
        call(Request.Builder().url(url("/api/auth/callback/credentials")).post(form).build()) { } // 302 either way
        return session()
    }

    /** Starts OIDC: the state and PKCE cookies stay in the jar. Returns the IdP page to open in the browser. */
    suspend fun startOidc(): HttpUrl {
        val form = FormBody.Builder().add("csrfToken", csrf()).add("callbackUrl", base.toString()).build()
        return call(Request.Builder().url(url("/api/auth/signin/oidc")).post(form).build()) { response ->
            response.header("Location")?.toHttpUrlOrNull()?.takeIf { it.isHttps && it.host != base.host }
                ?: throw IOException("No IdP address in the sign-in answer")
        }
    }

    /** Finishes OIDC with the address the IdP sent the browser back to. Null = failed or not our callback. */
    suspend fun finishOidc(returned: String?): User? {
        val callback = returned?.toHttpUrlOrNull() ?: return null
        if (callback.newBuilder().query(null).fragment(null).build() != url(OIDC_CALLBACK)) return null
        call(Request.Builder().url(callback).build()) { } // 302 either way
        return session()
    }

    /** Server-side sign-out (clears the session cookie). Callers clear the jar themselves afterwards. */
    suspend fun signOut() {
        val form = FormBody.Builder().add("csrfToken", csrf()).add("callbackUrl", base.toString()).build()
        call(Request.Builder().url(url("/api/auth/signout")).post(form).build()) { }
    }

    fun url(path: String): HttpUrl = base.resolve(path)!!

    /** The signed-in user's id from the `chapterly-uid` cookie `GET /api/reader/library` sets (stamped on unsent progress). */
    fun uid(jar: PersistentCookieJar): Long? =
        jar.loadForRequest(base).firstOrNull { it.name == "chapterly-uid" }?.value?.toLongOrNull()

    private fun get(path: String) = Request.Builder().url(url(path)).build()

    private suspend fun <T> call(request: Request, read: (Response) -> T): T =
        withContext(Dispatchers.IO) { http.newCall(request).execute().use(read) }

    private fun Response.ok(): Response = also { if (!isSuccessful) throw IOException("HTTP $code for ${request.url.encodedPath}") }

    companion object {
        const val OIDC_CALLBACK = "/api/auth/callback/oidc"

        /** Parses a user-entered server address; only https (the session cookie must not travel in clear). */
        fun parseBase(input: String): HttpUrl? {
            val trimmed = input.trim().trimEnd('/')
            val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
            val url = withScheme.toHttpUrlOrNull() ?: return null
            return url.takeIf { it.isHttps }?.newBuilder()?.encodedPath("/")?.query(null)?.fragment(null)?.build()
        }

        fun httpClient(jar: PersistentCookieJar, onSignedOut: () -> Unit): OkHttpClient = OkHttpClient.Builder()
            .cookieJar(jar)
            // A connection that is up but passes nothing (train, tunnel) would otherwise hang a sync for minutes.
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(false) // Auth.js answers sign-in posts with redirects; we check /session instead
            .addInterceptor(SignedOutInterceptor(onSignedOut))
            .build()
    }
}

/** A 401 from the reader API means the session is gone (expired, revoked, or signed out elsewhere). */
class SignedOutInterceptor(private val onSignedOut: () -> Unit) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        if (response.code == 401 && chain.request().url.encodedPath.startsWith("/api/reader/")) onSignedOut()
        return response
    }
}
