package com.chapterly.app.net

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Cookie jar that keeps Auth.js cookies across app restarts. Only persistent cookies (with an
 * expiry, e.g. the session token) are saved; session cookies like the csrf token die with the process,
 * as in a browser. Each saved entry is "<origin>\t<Set-Cookie string>" so host-only cookies re-parse.
 */
class PersistentCookieJar(
    load: () -> Set<String>,
    private val save: (Set<String>) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) : CookieJar {
    private data class Entry(val origin: HttpUrl, val cookie: Cookie)

    private val entries = load().mapNotNull { line ->
        val (origin, raw) = line.split('\t', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        val url = origin.toHttpUrlOrNull() ?: return@mapNotNull null
        Cookie.parse(url, raw)?.let { Entry(url, it) }
    }.filter { it.cookie.expiresAt > now() }.toMutableList()

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = add(url, cookies)

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        entries.map { it.cookie }.filter { it.expiresAt > now() && it.matches(url) }

    @Synchronized
    fun add(url: HttpUrl, cookies: List<Cookie>) {
        val origin = url.resolve("/")!!
        for (c in cookies) {
            entries.removeAll { it.cookie.name == c.name && it.cookie.domain == c.domain && it.cookie.path == c.path }
            if (c.expiresAt > now()) entries += Entry(origin, c) // an expired Set-Cookie is a delete
        }
        persist()
    }

    @Synchronized
    fun clear() {
        entries.clear()
        persist()
    }

    private fun persist() =
        save(entries.filter { it.cookie.persistent }.map { "${it.origin}\t${it.cookie}" }.toSet())
}
