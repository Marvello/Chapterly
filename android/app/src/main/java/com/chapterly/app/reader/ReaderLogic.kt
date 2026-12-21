package com.chapterly.app.reader

// Pure parts of the reading view (web lib/reader/scroll.ts + blocks.ts, adapted to a list of paragraphs).

/**
 * Drops elements hidden by an inline `display:none` (clean() keeps that style because sites hide watermarks
 * with it, and Android's Html parser ignores CSS). shortcut: handles non-nested same-tag elements only (what
 * the sites do); a hidden element containing the same tag needs a real DOM parser.
 */
private val HIDDEN = Regex("""<(\w+)\b[^>]*\bstyle\s*=\s*"[^"]*display\s*:\s*none[^"]*"[^>]*>[\s\S]*?</\1\s*>""", RegexOption.IGNORE_CASE)

fun stripHidden(html: String): String = html.replace(HIDDEN, "")

/** One paragraph on screen: which chapter, its index among that chapter's `count` paragraphs. */
data class ParaRef(val chapterId: Long, val idx: Int, val para: Int, val count: Int)

/**
 * The chapter at the top of the screen and how far through it (by paragraph). `topPara` is the first paragraph
 * still visible, `hiddenShare` how much of it (0..1) is scrolled off. `atEnd` = scrolled to the very bottom: the
 * end of the last chapter, fraction 1 (web lib/view readingList relies on it).
 */
fun positionOf(novelId: Long, topPara: ParaRef?, last: ParaRef?, hiddenShare: Double, atEnd: Boolean): Position? {
    if (atEnd && last != null) return Position(novelId, last.chapterId, last.idx, 1.0)
    val p = topPara ?: return null
    val fraction = if (p.count > 0) ((p.para + hiddenShare.coerceIn(0.0, 1.0)) / p.count).coerceIn(0.0, 1.0) else 0.0
    return Position(novelId, p.chapterId, p.idx, fraction)
}

/** The paragraph to scroll to for a saved fraction. */
fun paraFor(fraction: Double, count: Int) = if (count <= 0) 0 else (fraction * count).toInt().coerceIn(0, count - 1)

/**
 * Add a loaded chapter after `afterId` (dropped if the list moved on meanwhile: a jump, or it's already there).
 * Past `max`, the oldest are trimmed, but only those scrolled off the top (`above`).
 */
fun <T> appendBlock(prev: List<T>, afterId: Long, b: T, max: Int, above: Set<Long>, id: (T) -> Long): List<T> {
    if (prev.lastOrNull()?.let(id) != afterId || prev.any { id(it) == id(b) }) return prev
    val next = prev + b
    var drop = 0
    while (next.size - drop > max && id(next[drop]) in above) drop++
    return next.drop(drop)
}
