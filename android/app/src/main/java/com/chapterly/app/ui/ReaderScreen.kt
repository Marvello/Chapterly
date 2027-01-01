package com.chapterly.app.ui

import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.isSystemInDarkTheme
import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.chapterly.app.reader.AuthException
import com.chapterly.app.reader.Decision
import com.chapterly.app.reader.ParaRef
import com.chapterly.app.reader.Position
import com.chapterly.app.reader.TocEntry
import com.chapterly.app.reader.appendBlock
import com.chapterly.app.reader.decide
import com.chapterly.app.reader.fetchChapter
import com.chapterly.app.reader.label
import com.chapterly.app.reader.paraFor
import com.chapterly.app.reader.positionOf
import com.chapterly.app.reader.savedFromLibrary
import com.chapterly.app.reader.savedProgress
import com.chapterly.app.reader.stripHidden
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** A chapter in the reading view; paras null = not downloaded (offline). */
private class Block(val entry: TocEntry, val paras: List<AnnotatedString>?)

/** One row of the list: a paragraph (para ≥ 0), a stub for an undownloaded chapter (para = -1), or a chapter gap (-2). */
private data class Row(val block: Block, val para: Int) {
    val key get() = "${block.entry.id}:$para"
}

private const val LEAD = 1 // list items before the first row: the "previous chapter" link (always emitted, maybe empty)
private const val MAX_BLOCKS = 5 // chapters kept in the list (more while all are on screen)

private fun paragraphs(html: String): List<AnnotatedString> {
    val text = AnnotatedString.fromHtml(stripHidden(html))
    val out = mutableListOf<AnnotatedString>()
    var start = 0
    while (start <= text.length) {
        val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
        val part = text.subSequence(start, end)
        if (part.isNotBlank()) out += part
        start = end + 1
    }
    return out
}

/** The chapter (phone copy, else server); a stub when unreachable. AuthException propagates. */
private suspend fun loadBlock(env: Env, novelId: Long, toc: List<TocEntry>, entry: TocEntry): Pair<Block, List<TocEntry>> =
    try {
        val (ch, fresh) = fetchChapter(env.session.api, env.session.store, novelId, toc, entry.id)
        Block(entry, ch?.let { withContext(Dispatchers.Default) { paragraphs(it.html) } }) to fresh
    } catch (e: AuthException) {
        throw e
    } catch (_: Exception) {
        Block(entry, null) to toc
    }

private data class Colors(val bg: Color, val fg: Color)

@Composable
private fun themeColors(theme: String): Colors {
    val t = LocalTokens.current
    return when (theme) {
        "light" -> Colors(Color(0xFFFAF7F2), Color(0xFF2A2420))
        "sepia" -> Colors(Color(0xFFF4ECD8), Color(0xFF5B4636))
        "dark" -> Colors(Color(0xFF1C1916), Color(0xFFF3ECE2))
        else -> Colors(t.page, t.primary)
    }
}

private val WIDTH_DP = mapOf("narrow" to 512, "normal" to 672, "wide" to 832)

/** The first paragraph still on screen + how much of it is scrolled off, the last row, and "at the bottom". */
private fun currentPosition(novelId: Long, rows: List<Row>, list: LazyListState): Position? {
    val info = list.layoutInfo
    val visible = info.visibleItemsInfo.filter { it.offset + it.size > info.viewportStartOffset }
    val byKey = rows.associateBy { it.key }
    val top = visible.firstNotNullOfOrNull { v -> byKey[v.key]?.takeIf { it.para >= 0 }?.let { it to v } }
    val ref = { r: Row -> ParaRef(r.block.entry.id, r.block.entry.idx, r.para, r.block.paras?.size ?: 0) }
    val lastBlock = rows.lastOrNull()?.block
    return positionOf(
        novelId,
        top?.let { ref(it.first) },
        lastBlock?.let { ParaRef(it.entry.id, it.entry.idx, 0, 0) },
        top?.let { (_, v) -> (info.viewportStartOffset - v.offset).toDouble() / v.size.coerceAtLeast(1) } ?: 0.0,
        atEnd = rows.isNotEmpty() && !list.canScrollForward && lastBlock?.paras != null,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(env: Env, novelId: Long, startId: Long) {
    val session = env.session
    val scope = rememberCoroutineScope()
    var toc by remember { mutableStateOf<List<TocEntry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var blocks by remember { mutableStateOf<List<Block>>(emptyList()) }
    var here by remember { mutableStateOf<Position?>(null) }
    var banner by remember { mutableStateOf<Position?>(null) }
    var dismissed by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<Position?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var barHidden by remember { mutableStateOf(false) }
    var jumped by remember { mutableStateOf(false) } // the next scroll change is ours, not the reader's
    var restoreTo by remember { mutableStateOf<Pair<Long, Double>?>(null) }
    var gen by remember { mutableIntStateOf(0) } // bumped by every jump; stale loads are dropped
    var appending by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val settings = env.prefs.reader
    val colors = themeColors(settings.theme)

    val rows = remember(blocks) {
        blocks.flatMap { b -> (if (b.paras == null) listOf(Row(b, -1)) else b.paras.indices.map { Row(b, it) }) + Row(b, -2) }
    }

    fun signedOut(e: Throwable) { if (e is AuthException) session.sync() } // the sync's 401 handling signs out

    suspend fun openAt(entry: TocEntry, list0: List<TocEntry>, fraction: Double) {
        val g = ++gen
        try {
            val (block, fresh) = loadBlock(env, novelId, list0, entry)
            if (g != gen) return
            if (fresh !== list0) toc = fresh
            restoreTo = entry.id to fraction
            blocks = listOf(block)
        } catch (e: AuthException) { signedOut(e) }
    }

    // Open once: the toc (fetched if missing or stale, else the chapter may not be in it), saved spot, first chapter.
    LaunchedEffect(novelId) {
        val store = session.store
        val novel = store.getLibrary()?.find { it.id == novelId }
        var l = store.getToc(novelId)
        if (l == null || (novel != null && l.size != novel.chaptersFetched)) {
            try { l = session.api.toc(novelId).also { store.setToc(novelId, it) } } catch (e: Exception) { signedOut(e) }
        }
        val t = l.orEmpty()
        saved = savedProgress(novel?.let(::savedFromLibrary), store.getOutbox(novelId))
        toc = t
        title = novel?.title ?: ""
        loaded = true
        t.find { it.id == startId }?.let { openAt(it, t, if (saved?.chapterId == it.id) saved!!.fraction else 0.0) }
    }

    // After a jump: scroll to the requested paragraph.
    LaunchedEffect(rows) {
        val (id, fraction) = restoreTo ?: return@LaunchedEffect
        val start = rows.indexOfFirst { it.block.entry.id == id }
        if (start < 0) return@LaunchedEffect
        restoreTo = null
        jumped = true
        list.scrollToItem(LEAD + start + paraFor(fraction, rows[start].block.paras?.size ?: 0))
    }

    // Near the end: load the next chapter (stop after a not-downloaded stub).
    LaunchedEffect(rows, toc) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }.distinctUntilChanged().collect { lastVisible ->
            val last = blocks.lastOrNull() ?: return@collect
            if (appending || last.paras == null || lastVisible < LEAD + rows.size - 15) return@collect
            val next = toc.getOrNull(toc.indexOfFirst { it.id == last.entry.id } + 1) ?: return@collect
            appending = true
            val g = gen
            try {
                val (block, fresh) = loadBlock(env, novelId, toc, next)
                if (g == gen) {
                    if (fresh !== toc) toc = fresh
                    val firstVisible = list.firstVisibleItemIndex - LEAD
                    val above = blocks.filter { b -> rows.indexOfLast { it.block === b } < firstVisible }.map { it.entry.id }.toSet()
                    blocks = appendBlock(blocks, last.entry.id, block, MAX_BLOCKS, above) { it.entry.id }
                }
            } catch (e: AuthException) { signedOut(e) } finally { appending = false }
        }
    }

    // Hide the top bar while scrolling down, show it on the way up.
    LaunchedEffect(list) {
        var prev = 0 to 0
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.collect { cur ->
            val down = cur.first > prev.first || (cur.first == prev.first && cur.second > prev.second)
            barHidden = !jumped && down && (cur.first > 0 || cur.second > 200)
            jumped = false
            prev = cur
        }
    }

    val rowsNow by rememberUpdatedState(rows)
    /** Save the spot when it moves forward; offer to go back to a further saved spot ("behind"). */
    fun track(): Position? {
        val cur = currentPosition(novelId, rowsNow, list) ?: return null
        here = cur
        when (decide(cur, saved)) {
            Decision.SAVE -> { saved = cur; banner = null; return cur }
            Decision.BEHIND -> if (!dismissed) banner = saved
            Decision.SAME -> Unit
        }
        return null
    }
    fun queue(p: Position?, force: Boolean = false, then: (() -> Unit)? = null) =
        session.launch { p?.let { session.queue(it, force) }; then?.invoke() }

    LaunchedEffect(Unit) {
        while (true) { delay(5_000); queue(track()) }
    }
    // Backgrounded: save and send now (web: visibilitychange → hidden). Leaving: save, then re-read lists and sync.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) queue(track()) { session.sync(flushOnly = true) } }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            queue(track()) { session.bump(); session.sync() }
        }
    }

    val hereIdx = toc.indexOfFirst { it.id == here?.chapterId }.takeIf { it >= 0 }
        ?: toc.indexOfFirst { it.id == blocks.firstOrNull()?.entry?.id }
    val first = blocks.firstOrNull()
    val prev = first?.let { f -> toc.getOrNull(toc.indexOfFirst { it.id == f.entry.id } - 1) }
    val atEnd = blocks.isNotEmpty() && toc.lastOrNull()?.id == blocks.last().entry.id
    val fontFamily = if (settings.font == "serif") FontFamily.Serif else FontFamily.Default
    val textStyle = TextStyle(color = colors.fg, fontSize = settings.fontSize.sp, lineHeight = settings.lineHeight.em, fontFamily = fontFamily)

    // The reader's theme can differ from the phone's: keep the clock and battery icons readable on it.
    val view = LocalView.current
    val systemDark = isSystemInDarkTheme()
    val lightBg = colors.bg.luminance() > 0.5f
    DisposableEffect(view, lightBg, systemDark) {
        val bars = (view.context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view) }
        fun icons(dark: Boolean) { bars?.isAppearanceLightStatusBars = dark; bars?.isAppearanceLightNavigationBars = dark }
        icons(lightBg)
        onDispose { icons(!systemDark) }
    }

    Box(Modifier.fillMaxSize().background(colors.bg)) {
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 112.dp, bottom = 120.dp), // clear of the bars
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val inner = Modifier.widthIn(max = (WIDTH_DP[settings.width] ?: 672).dp).fillMaxWidth()
            item("prev") { // always present: LEAD counts it
                if (prev != null) Text("← ${prev.label()}", style = textStyle.copy(fontSize = 14.sp), color = colors.fg.copy(alpha = 0.75f),
                    modifier = inner.clickable { scope.launch { openAt(prev, toc, 0.0) } }.padding(bottom = 32.dp))
            }
            if (loaded && toc.isEmpty()) item("empty") {
                Text("This novel isn't on the phone yet. Connect once to load it.", style = textStyle, modifier = inner.padding(bottom = 16.dp))
            }
            items(rows.size, key = { rows[it].key }) { i ->
                val r = rows[i]
                when (r.para) {
                    -1 -> Text("${r.block.entry.label()}: not downloaded. Connect to load it.", style = textStyle,
                        color = colors.fg.copy(alpha = 0.75f), modifier = inner)
                    -2 -> Spacer(inner.height(64.dp))
                    else -> Text(r.block.paras!![r.para], style = textStyle, modifier = inner.padding(bottom = (settings.fontSize * 0.8).dp))
                }
            }
            if (atEnd) item("end") {
                Text("You're caught up.", style = textStyle.copy(fontSize = 14.sp), color = colors.fg.copy(alpha = 0.7f),
                    modifier = Modifier.padding(vertical = 32.dp))
            }
        }

        // Text scrolls under the status bar once the top bar is hidden: keep it off the clock.
        Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(colors.bg))
        AnimatedVisibility(!barHidden, enter = slideInVertically { -it }, exit = slideOutVertically { -it }) {
            Column(Modifier.fillMaxWidth().background(colors.bg).statusBarsPadding()) {
                Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { env.nav.pop() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to chapters", tint = colors.fg)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(title, color = colors.fg, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                        if (hereIdx >= 0) Row {
                            Text(toc[hereIdx].label(), color = colors.fg.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(" ${hereIdx + 1} / ${toc.size}", color = colors.fg.copy(alpha = 0.7f), fontSize = 13.sp)
                        }
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Filled.Settings, contentDescription = "Reading settings", tint = colors.fg)
                    }
                }
                // How far into the novel; updates with the 5 s position tick.
                val f = if (hereIdx >= 0 && toc.isNotEmpty()) ((hereIdx + (here?.fraction ?: 0.0)) / toc.size).toFloat() else 0f
                Box(Modifier.fillMaxWidth().height(2.dp).background(colors.fg.copy(alpha = 0.12f))) {
                    Box(Modifier.fillMaxWidth(f).height(2.dp).background(colors.fg.copy(alpha = 0.4f)))
                }
            }
        }

        banner?.let { b ->
            Column(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(8.dp).widthIn(max = 576.dp).fillMaxWidth()
                    .background(colors.bg, RoundedCornerShape(12.dp)).border(1.dp, colors.fg.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    val label = toc.find { it.id == b.chapterId }?.label() ?: com.chapterly.app.reader.chapterLabel(null, b.idx)
                    Text("Your progress is at $label (${(b.fraction * 100).roundToInt()}%).", color = colors.fg, fontSize = 14.sp,
                        modifier = Modifier.weight(1f))
                    IconButton(onClick = { dismissed = true; banner = null }) { Icon(Icons.Filled.Close, contentDescription = "Dismiss", tint = colors.fg) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(modifier = Modifier.weight(1f), onClick = {
                        val cur = currentPosition(novelId, rows, list) ?: return@OutlinedButton
                        saved = cur
                        banner = null
                        queue(cur, force = true) { session.sync(flushOnly = true) }
                    }) { Text("Set progress here", color = colors.fg) }
                    OutlinedButton(modifier = Modifier.weight(1f), onClick = {
                        val s = saved ?: return@OutlinedButton
                        val entry = toc.find { it.id == s.chapterId } ?: return@OutlinedButton
                        banner = null
                        scope.launch { openAt(entry, toc, s.fraction) }
                    }) { Text("Go to it", color = colors.fg, fontWeight = FontWeight.Medium) }
                }
            }
        }
    }

    if (showSettings) {
        ModalBottomSheet(onDismissRequest = { showSettings = false }, containerColor = colors.bg,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { // half height cuts off the last options
            ReaderSettingsSheet(env, colors.fg)
        }
    }
}

@Composable
private fun ReaderSettingsSheet(env: Env, fg: Color) {
    val s = env.prefs.reader
    fun set(n: ReaderSettings) = env.prefs.updateReader(n)
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Text size", color = fg, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { set(s.copy(fontSize = (s.fontSize - 2).coerceAtLeast(ReaderSettings.FONT_SIZE.first))) }) { Text("A−", color = fg) }
            Spacer(Modifier.padding(4.dp))
            OutlinedButton(onClick = { set(s.copy(fontSize = (s.fontSize + 2).coerceAtMost(ReaderSettings.FONT_SIZE.last))) }) { Text("A+", color = fg) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Line spacing", color = fg, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { set(s.copy(lineHeight = (((s.lineHeight - 0.1f) * 10).roundToInt() / 10f).coerceAtLeast(ReaderSettings.LINE_MIN))) }) { Text("−", color = fg) }
            Spacer(Modifier.padding(4.dp))
            OutlinedButton(onClick = { set(s.copy(lineHeight = (((s.lineHeight + 0.1f) * 10).roundToInt() / 10f).coerceAtMost(ReaderSettings.LINE_MAX))) }) { Text("+", color = fg) }
        }
        Choice("Theme", ReaderSettings.THEMES, s.theme, fg) { set(s.copy(theme = it)) }
        Choice("Font", ReaderSettings.FONTS, s.font, fg) { set(s.copy(font = it)) }
        Choice("Text width", ReaderSettings.WIDTHS, s.width, fg) { set(s.copy(width = it)) }
    }
}

/** One row of mutually exclusive options; each theme option previews itself. */
@Composable
private fun Choice(label: String, options: List<String>, value: String, fg: Color, onPick: (String) -> Unit) {
    Column {
        Text(label, color = fg, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { o ->
                val preview = if (label == "Theme") themeColors(o) else null
                val selected = o == value
                Box(
                    Modifier.weight(1f).heightIn(min = 44.dp)
                        .background(preview?.bg ?: Color.Transparent, RoundedCornerShape(6.dp))
                        .border(if (selected) 2.dp else 1.dp, (preview?.fg ?: fg).copy(alpha = if (selected) 1f else 0.4f), RoundedCornerShape(6.dp))
                        .clickable { onPick(o) }
                        .semantics { this.selected = selected },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(o.replaceFirstChar { it.uppercase() }, color = preview?.fg ?: fg,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        fontFamily = if (label == "Font" && o == "serif") FontFamily.Serif else null)
                }
            }
        }
    }
}
