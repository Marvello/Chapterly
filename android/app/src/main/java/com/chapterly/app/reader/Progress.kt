package com.chapterly.app.reader

// Port of web/lib/reader/progress.ts + plan.ts: progress only moves forward on its own; moving back needs the
// reader's confirmation (force). Keep in step with the web copies.

fun compare(a: Position, b: Position): Int =
    a.idx.compareTo(b.idx).takeIf { it != 0 } ?: a.chapterId.compareTo(b.chapterId).takeIf { it != 0 }
    ?: a.fraction.compareTo(b.fraction)

fun savedFromLibrary(n: LibraryNovel): Position? {
    val ch = n.progressChapterId ?: return null
    val idx = n.progressIdx ?: return null
    return Position(n.id, ch, idx, n.progressFraction ?: 0.0)
}

/** What this device treats as saved: the further of server and pending, unless pending is a confirmed move back. */
fun savedProgress(stored: Position?, pending: OutboxEntry?): Position? {
    val p = pending?.pos ?: return stored
    if (pending.force || stored == null) return p
    return if (compare(p, stored) >= 0) p else stored
}

/** A library row as this device knows it: unsent progress applied and, with the toc on the phone, unread recounted. */
fun withPending(n: LibraryNovel, pending: OutboxEntry?, toc: List<TocEntry>?): LibraryNovel {
    val stored = savedFromLibrary(n)
    val p = savedProgress(stored, pending)
    if (pending == null || p == null || p == stored) return n
    val at = toc?.indexOfFirst { it.id == p.chapterId } ?: -1
    return n.copy(
        progressChapterId = p.chapterId, progressIdx = p.idx, progressFraction = p.fraction, readAt = pending.readAt,
        unread = if (at >= 0) toc!!.size - 1 - at else n.unread,
    )
}

fun mergeOutbox(prev: OutboxEntry?, next: OutboxEntry) = next.copy(force = next.force || prev?.force == true)

enum class Decision { SAVE, BEHIND, SAME }

/** BEHIND only for an earlier chapter: scrolling back inside the saved chapter (re-reading) is ignored. */
fun decide(current: Position, saved: Position?): Decision {
    if (saved == null || compare(current, saved) > 0) return Decision.SAVE
    return if (compare(current.copy(fraction = 0.0), saved.copy(fraction = 0.0)) < 0) Decision.BEHIND else Decision.SAME
}

enum class ChapterState { READ, CURRENT, UNREAD }

fun chapterState(c: TocEntry, saved: Position?): ChapterState = when {
    saved == null -> ChapterState.UNREAD
    c.id == saved.chapterId -> ChapterState.CURRENT
    compare(Position(saved.novelId, c.id, c.idx, 0.0), saved.copy(fraction = 0.0)) < 0 -> ChapterState.READ
    else -> ChapterState.UNREAD
}

data class Fetch(val after: Long?, val count: Int)
data class CachePlan(val fetch: List<Fetch>, val evict: List<Long>)

/** The slice of the toc to keep: from the current chapter (the start when only pinned) `ahead` on, or to the end when pinned. */
private fun keepRange(toc: List<TocEntry>, progress: Position?, pinned: Boolean, ahead: Int): IntRange {
    val start = maxOf(0, if (progress != null) toc.indexOfFirst { it.id == progress.chapterId } else 0)
    val end = if (pinned) toc.size else minOf(toc.size, start + 1 + ahead)
    return start until end
}

data class Count(val wanted: Int, val have: Int)

fun offlineCount(toc: List<TocEntry>, cached: Set<Long>, progress: Position?, pinned: Boolean, ahead: Int = 50): Count {
    if (progress == null && !pinned) return Count(0, 0)
    val r = keepRange(toc, progress, pinned, ahead)
    return Count(r.count(), r.count { toc[it].id in cached })
}

fun planCache(
    toc: List<TocEntry>, cached: Set<Long>, progress: Position?, pinned: Boolean,
    ahead: Int = 50, keepBehind: Int = 20, batch: Int = 200,
): CachePlan {
    if (progress == null && !pinned) return CachePlan(emptyList(), emptyList())
    val r = keepRange(toc, progress, pinned, ahead)
    val fetch = mutableListOf<Fetch>()
    var open = false // a run is open while the chapters before i were all missing
    for (i in r) {
        if (toc[i].id in cached) { open = false; continue }
        if (!open || fetch.last().count == batch) {
            fetch += Fetch(if (i > 0) toc[i - 1].id else null, 0)
            open = true
        }
        fetch[fetch.size - 1] = fetch.last().let { it.copy(count = it.count + 1) }
    }
    val evict = toc.take(maxOf(0, r.first - keepBehind)).map { it.id }.filter { it in cached }
    return CachePlan(fetch, evict)
}

