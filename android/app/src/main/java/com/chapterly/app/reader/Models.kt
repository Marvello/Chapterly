package com.chapterly.app.reader

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy

// Shapes of the web API (web/lib/db.ts, web/lib/reader/types.ts). Library rows are snake_case (raw db.js rows);
// everything else is camelCase, hence two Json configs.

/** Camel-case API bodies (chapters, positions, account). */
val apiJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

/** Library rows (`GET /api/reader/library`), straight db.js columns. */
@OptIn(ExperimentalSerializationApi::class)
val rowJson = Json { ignoreUnknownKeys = true; explicitNulls = false; namingStrategy = JsonNamingStrategy.SnakeCase }

/** One row of the merged library: management fields + this user's reading progress (web `LibraryNovel`). */
@Serializable
data class LibraryNovel(
    val id: Long,
    val tocUrl: String,
    val title: String? = null,
    val author: String? = null,
    val description: String? = null,
    val coverUrl: String? = null,
    val parser: String? = null,
    val status: String = "active", // active | paused | completed
    val checkIntervalMin: Int = 1440,
    val lastCheckedAt: String? = null,
    val lastError: String? = null,
    val checkRequestedAt: String? = null,
    val checkFinishedAt: String? = null,
    val checkRetryAt: String? = null,
    val seriesStatus: String = "ongoing", // ongoing | completed | dropped
    val seriesStatusManual: Int = 0,
    val epubEnabled: Int = 1,
    val epubPath: String? = null,
    val createdAt: String = "",
    val chaptersTotal: Int = 0,
    val chaptersFetched: Int = 0,
    val chaptersFailing: Int = 0,
    val chaptersNew: Int = 0,
    val lastFetchedAt: String? = null,
    val nextRetryAt: String? = null,
    val unread: Int? = null, // null until the novel is started
    val progressChapterId: Long? = null,
    val progressIdx: Int? = null,
    val progressFraction: Double? = null,
    val readAt: String? = null,
    val shelfHiddenReadAt: String? = null,
)

@Serializable
data class TocEntry(val id: Long, val idx: Int, val title: String? = null)

/** A chapter kept on the phone (also what `/chapters` returns). */
@Serializable
data class StoredChapter(val id: Long, val novelId: Long, val idx: Int, val title: String? = null, val html: String)

/** A reading position: chapter + how far through it (0..1). Ordered by (idx, chapterId, fraction). */
data class Position(val novelId: Long, val chapterId: Long, val idx: Int, val fraction: Double)

/** Unsent progress for one novel. force = the reader confirmed moving back. */
data class OutboxEntry(val pos: Position, val readAt: String, val force: Boolean, val uid: Long?)

/** What the server stored (`PUT /progress` answer). */
@Serializable
data class ReaderPosition(val novelId: Long, val chapterId: Long, val idx: Int, val fraction: Double, val readAt: String)

@Serializable
data class ProgressResult(val saved: Boolean, val position: ReaderPosition? = null)

@Serializable
data class Account(
    val name: String? = null,
    val email: String,
    val signIn: List<String> = emptyList(),
    val version: String = "",
    val workerSeenAt: String? = null,
    val tickMin: Int = 1,
    val cleanVersion: Int? = null,
)

@Serializable
data class FailingChapter(
    val id: Long, val idx: Int, val title: String? = null, val url: String,
    val error: String? = null, val attempts: Int, @SerialName("retry_at") val retryAt: String? = null, // manage.ts sends db.js columns
)

@Serializable
data class Problems(val failing: List<FailingChapter>, val maxAttempts: Int)

/** A chapter's display name: its title, else its number (idx is 0-based; titles can be ""). */
fun chapterLabel(title: String?, idx: Int) = title?.takeIf { it.isNotEmpty() } ?: "Chapter ${idx + 1}"
fun TocEntry.label() = chapterLabel(title, idx)
