package com.chapterly.app.reader

import java.net.URI
import java.time.Instant
import kotlin.math.abs
import kotlin.math.floor

// Port of web/lib/view.ts (display rules). Keep in step with the web copy, esp. nextCheckAt ↔ worker isDue.

enum class Status(val label: String) {
    PAUSED("Paused"), FETCHING_INFO("Fetching info…"), CHECKING("Checking…"), ERROR("Error"), ACTIVE("Active")
}

private fun ms(iso: String?): Long? = iso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

/** A check is queued ("check now") or running (started after the last finish). */
fun isChecking(n: LibraryNovel) = n.checkRequestedAt != null ||
    (n.lastCheckedAt != null && n.lastCheckedAt > (n.checkFinishedAt ?: ""))

fun novelStatus(n: LibraryNovel): Status = when {
    n.status == "paused" -> Status.PAUSED
    n.title == null && n.checkFinishedAt == null -> Status.FETCHING_INFO
    isChecking(n) -> Status.CHECKING
    n.lastError != null -> Status.ERROR
    else -> Status.ACTIVE
}

/** Share of chapters fetched, 0–100. */
fun fetchedPct(n: LibraryNovel) = if (n.chaptersTotal > 0) Math.round(n.chaptersFetched * 100.0 / n.chaptersTotal).toInt() else 0

/** Title, else the site's hostname until the first check names the novel. */
fun displayTitle(n: LibraryNovel): String =
    n.title ?: runCatching { URI(n.tocUrl).host }.getOrNull()?.takeIf { it.isNotEmpty() } ?: n.tocUrl

/** Fraction-1 "reached the end" signal exists only since this build; older progress counts as finished. */
const val FINISH_SIGNAL_SINCE = "2026-11-10T01:18:00.000Z"

fun hasMoreToRead(n: LibraryNovel) = (n.unread ?: 0) > 0 ||
    (n.unread == 0 && (n.progressFraction ?: 0.0) < 1 && (n.readAt ?: "") >= FINISH_SIGNAL_SINCE)

data class ReadingLists(val unread: List<LibraryNovel>, val caughtUp: List<LibraryNovel>)

/** Reading home: started, not hidden from the shelf; more-to-read first, then caught up; each newest-read first. */
fun readingList(rows: List<LibraryNovel>): ReadingLists {
    val started = rows.filter { it.progressChapterId != null && it.shelfHiddenReadAt != it.readAt }
        .sortedByDescending { it.readAt ?: "" }
    return ReadingLists(started.filter(::hasMoreToRead), started.filterNot(::hasMoreToRead))
}

/** Whole percent, rounded down so 100 means done. */
fun pct(part: Number, whole: Number): Int {
    val w = whole.toDouble()
    return if (w > 0) floor(part.toDouble() / w * 100).toInt().coerceIn(0, 100) else 0
}

/** Position among the fetched chapters, as the reader's top bar counts it. */
fun position(n: LibraryNovel) = n.chaptersFetched - (n.unread ?: 0)

/** How far through the fetched chapters the reader is, 0..1. */
fun readProgress(n: LibraryNovel): Double {
    val unread = n.unread ?: return 0.0
    if (n.chaptersFetched == 0) return 0.0
    val before = n.chaptersFetched - unread - 1
    return ((before + (n.progressFraction ?: 0.0)) / n.chaptersFetched).coerceIn(0.0, 1.0)
}

data class Backlog(val total: Int, val fetched: Int, val failing: Int)

fun fetchBacklog(rows: List<LibraryNovel>) =
    Backlog(rows.sumOf { it.chaptersTotal }, rows.sumOf { it.chaptersFetched }, rows.sumOf { it.chaptersFailing })

/** Stable hue (0–359) for a title's placeholder cover (same as web, so a novel looks the same on both). */
fun coverHue(title: String): Int {
    var h = 0L
    var i = 0
    while (i < title.length) {
        val cp = title.codePointAt(i)
        h = (h * 31 + cp) and 0xFFFFFFFFL
        i += Character.charCount(cp)
    }
    return (h % 360).toInt()
}

enum class LibrarySort(val label: String) {
    NEW("New first"), TITLE("Title"), UPDATED("Recently updated"), ADDED("Recently added"), CHAPTERS("Most chapters")
}

enum class LibraryFilter(val label: String) {
    ALL("All"), NEW("Has new chapters"), ONGOING("Ongoing"), COMPLETED("Completed"), DROPPED("Dropped"),
    ERROR("Errors"), PAUSED("Paused")
}

private fun matches(n: LibraryNovel, f: LibraryFilter) = when (f) {
    LibraryFilter.ALL -> true
    LibraryFilter.NEW -> n.chaptersNew > 0
    LibraryFilter.ERROR -> novelStatus(n) == Status.ERROR
    LibraryFilter.PAUSED -> n.status == "paused"
    else -> n.seriesStatus == f.name.lowercase()
}

/** Filter, search (title / author, case-insensitive) and sort; ties fall back to title. */
fun queryLibrary(rows: List<LibraryNovel>, sort: LibrarySort, filter: LibraryFilter, q: String): List<LibraryNovel> {
    val needle = q.trim().lowercase()
    val desc = compareByDescending<String?> { it ?: "" }
    val primary: Comparator<LibraryNovel> = when (sort) {
        LibrarySort.NEW -> compareByDescending { it.chaptersNew > 0 }
        LibrarySort.TITLE -> Comparator { _, _ -> 0 }
        LibrarySort.UPDATED -> compareBy(desc) { it.lastFetchedAt }
        LibrarySort.ADDED -> compareBy(desc) { it.createdAt }
        LibrarySort.CHAPTERS -> compareByDescending { it.chaptersTotal }
    }
    return rows.filter { matches(it, filter) && (needle.isEmpty() || "${displayTitle(it)}\n${it.author ?: ""}".lowercase().contains(needle)) }
        .sortedWith(primary.thenBy(String.CASE_INSENSITIVE_ORDER) { displayTitle(it) })
}

fun relativeTime(iso: String?, now: Long = System.currentTimeMillis()): String {
    val t = ms(iso) ?: return "never"
    val diff = now - t
    val a = abs(diff)
    if (a < 60_000) return "just now"
    val (n, unit) = when {
        a < 3_600_000 -> a / 60_000 to "m"
        a < 86_400_000 -> a / 3_600_000 to "h"
        else -> a / 86_400_000 to "d"
    }
    return if (diff >= 0) "$n$unit ago" else "in $n$unit"
}

fun nextCheckLabel(iso: String, now: Long = System.currentTimeMillis()) =
    if ((ms(iso) ?: 0) <= now) "due now" else "next ${relativeTime(iso, now)}"

/** No heartbeat for 3 ticks (at least 10 min) → the worker isn't running. */
fun workerDown(seenAt: String?, tickMin: Int, now: Long = System.currentTimeMillis()): Boolean {
    val t = ms(seenAt) ?: return true
    return now - t > maxOf(3 * tickMin, 10) * 60_000L
}

fun isSeriesDone(n: LibraryNovel) = n.seriesStatus == "completed" && n.chaptersTotal > 0 && n.chaptersFetched >= n.chaptersTotal

private const val WEEK_MIN = 7 * 24 * 60

/** When the worker will next check (same rule as worker/src/worker.js isDue). */
fun nextCheckAt(n: LibraryNovel): String? {
    val last = ms(n.lastCheckedAt) ?: return null
    val interval = if (n.seriesStatus == "dropped") maxOf(n.checkIntervalMin, WEEK_MIN) else n.checkIntervalMin
    val scheduled = Instant.ofEpochMilli(last + interval * 60_000L).toString()
    val retry = n.checkRetryAt ?: n.nextRetryAt
    return if (retry != null && (ms(retry) ?: Long.MAX_VALUE) < (ms(scheduled) ?: 0)) retry else scheduled
}

/** Check intervals offered (web/lib/validate.ts INTERVALS). */
val INTERVALS = listOf(360 to "Every 6 hours", 720 to "Every 12 hours", 1440 to "Daily", 4320 to "Every 3 days", 10080 to "Weekly")
val SERIES_STATUSES = listOf("ongoing" to "Ongoing", "completed" to "Completed", "dropped" to "Dropped")
