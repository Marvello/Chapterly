package com.chapterly.app.net

import com.chapterly.app.reader.Account
import com.chapterly.app.reader.AuthException
import com.chapterly.app.reader.BadRequestException
import com.chapterly.app.reader.HttpException
import com.chapterly.app.reader.LibraryNovel
import com.chapterly.app.reader.OutboxEntry
import com.chapterly.app.reader.Problems
import com.chapterly.app.reader.ProgressResult
import com.chapterly.app.reader.ReaderApi
import com.chapterly.app.reader.StoredChapter
import com.chapterly.app.reader.TocEntry
import com.chapterly.app.reader.apiJson
import com.chapterly.app.reader.rowJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/** The reader API under `/api/reader/` (web/lib/reader/httpApi.ts + the manage endpoints in web/lib/reader/manage.ts). */
class HttpReaderApi(private val base: HttpUrl, private val http: OkHttpClient) : ReaderApi {
    @Serializable private data class Added(val id: Long, val existing: Boolean = false)

    /** Origin header value: state-changing requests must come from the app's own origin (CSRF check, security.md). */
    private val origin = base.toString().trimEnd('/')
    private val jsonType = "application/json".toMediaType()

    private suspend fun send(path: String, method: String = "GET", body: JsonElement? = null): String = withContext(Dispatchers.IO) {
        val rb: RequestBody? = body?.toString()?.toRequestBody(jsonType)
        val req = Request.Builder().url(base.resolve(path)!!).method(method, rb)
            .apply { if (method != "GET") header("Origin", origin) }
            .build()
        http.newCall(req).execute().use { res ->
            val text = res.body.string()
            when {
                res.code == 401 -> throw AuthException()
                res.code == 400 -> throw BadRequestException(errorOf(text) ?: "HTTP 400")
                !res.isSuccessful -> throw HttpException(res.code, "HTTP ${res.code}")
                else -> text
            }
        }
    }

    override suspend fun library(): List<LibraryNovel> = rowJson.decodeFromString(send("/api/reader/library"))
    override suspend fun toc(novelId: Long): List<TocEntry> = apiJson.decodeFromString(send("/api/reader/novels/$novelId/toc"))
    override suspend fun chapters(novelId: Long, after: Long?, limit: Int): List<StoredChapter> =
        apiJson.decodeFromString(send("/api/reader/novels/$novelId/chapters?${after?.let { "after=$it&" } ?: ""}limit=$limit"))
    override suspend fun account(): Account = apiJson.decodeFromString(send("/api/reader/account"))

    override suspend fun putProgress(e: OutboxEntry): ProgressResult = apiJson.decodeFromString(send("/api/reader/progress", "PUT", buildJsonObject {
        put("novelId", e.pos.novelId); put("chapterId", e.pos.chapterId); put("fraction", e.pos.fraction)
        put("readAt", e.readAt); put("force", e.force); put("uid", e.uid)
    }))

    /** Returns the novel's id (an existing one when the URL is already in the library). 400 → the server's message. */
    suspend fun addNovel(url: String): Long =
        apiJson.decodeFromString<Added>(send("/api/reader/novels", "POST", buildJsonObject { put("url", url) })).id

    suspend fun checkAll() { send("/api/reader/check-all", "POST", buildJsonObject { }) }

    /** check, retry, pause, resume, hide, interval (Int), series (String), epub (Boolean). */
    suspend fun novelAction(novelId: Long, action: String, value: JsonPrimitive? = null) {
        send("/api/reader/novels/$novelId", "POST", buildJsonObject { put("action", action); value?.let { put("value", it) } })
    }

    suspend fun deleteNovel(novelId: Long) { send("/api/reader/novels/$novelId", "DELETE", buildJsonObject { }) } // body: the CSRF check wants JSON

    suspend fun problems(novelId: Long): Problems = apiJson.decodeFromString(send("/api/reader/novels/$novelId"))

    private fun errorOf(text: String) = runCatching { apiJson.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
}
