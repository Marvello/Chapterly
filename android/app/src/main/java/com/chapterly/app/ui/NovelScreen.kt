package com.chapterly.app.ui

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chapterly.app.reader.ChapterState
import com.chapterly.app.reader.LibraryNovel
import com.chapterly.app.reader.Position
import com.chapterly.app.reader.TocEntry
import com.chapterly.app.reader.chapterState
import com.chapterly.app.reader.displayTitle
import com.chapterly.app.reader.label
import com.chapterly.app.reader.savedFromLibrary
import com.chapterly.app.reader.savedProgress
import kotlinx.coroutines.launch

private data class NovelState(val novel: LibraryNovel?, val toc: List<TocEntry>, val cached: Set<Long>, val saved: Position?, val pinned: Boolean)

private suspend fun readState(env: Env, novelId: Long): NovelState {
    val store = env.session.store
    val novel = store.getLibrary()?.find { it.id == novelId }
    var toc = store.getToc(novelId)
    // Missing or stale (a sync that failed midway): fetch it now, else a chapter missing from it can't open.
    if (toc == null || (novel != null && toc.size != novel.chaptersFetched)) {
        try { toc = env.session.api.toc(novelId).also { store.setToc(novelId, it) } } catch (_: Exception) { /* "connect once" */ }
    }
    val saved = savedProgress(novel?.let(::savedFromLibrary), store.getOutbox(novelId))
    return NovelState(novel, toc.orEmpty(), store.cachedChapterIds(novelId), saved, novelId in store.pins())
}

@Composable
fun BackBar(label: String, onBack: () -> Unit) {
    TextButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
        Text(" $label", maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun NovelScreen(env: Env, novelId: Long) {
    val t = LocalTokens.current
    val scope = rememberCoroutineScope()
    val rev by env.session.rev.collectAsState()
    val online by env.session.online.collectAsState()
    var state by remember { mutableStateOf<NovelState?>(null) }
    LaunchedEffect(novelId, rev) { state = readState(env, novelId) }
    val listState = rememberLazyListState()
    val s = state ?: return
    val desc = env.prefs.chapterDesc
    val list = if (desc) s.toc.asReversed() else s.toc
    // Open scrolled to the current chapter (header rows come first).
    LaunchedEffect(s.saved?.chapterId, desc) {
        val i = list.indexOfFirst { it.id == s.saved?.chapterId }
        if (i >= 0) listState.scrollToItem(i + 1, -400)
    }
    val title = s.novel?.let(::displayTitle) ?: "Novel"
    val start = s.saved?.chapterId ?: s.toc.firstOrNull()?.id
    fun read(id: Long) = env.nav.push(Route.Reader(novelId, id))

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        // Sticky: the list opens scrolled far below the top.
        BackBar(env.nav.lastTab.label) { env.nav.pop() }
        HorizontalDivider(color = t.edge)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), state = listState) {
            item {
                Row(Modifier.padding(vertical = 16.dp)) {
                    Cover(s.novel?.coverUrl, title, Modifier.width(96.dp).height(144.dp), fontSize = 13)
                    Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, fontFamily = FontFamily.Serif, fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
                        s.novel?.author?.let { Text(it, color = t.muted) }
                        s.novel?.description?.let { Text(it, color = t.secondary, fontSize = 14.sp, maxLines = 4, overflow = TextOverflow.Ellipsis) }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    if (start != null) Button(onClick = { read(start) }) { Text(if (s.saved != null) "Continue" else "Start reading") }
                    FilterChip(
                        selected = s.pinned, label = { Text("Download unread") },
                        onClick = {
                            scope.launch {
                                env.session.store.setPin(novelId, !s.pinned)
                                state = readState(env, novelId)
                                env.session.sync()
                            }
                        },
                    )
                    // Check now, pause, interval, EPUB, delete: need the server.
                    if (online) OutlinedButton(onClick = { env.nav.push(Route.Manage(novelId)) }) {
                        Icon(Icons.Filled.Settings, contentDescription = null)
                        Text(" Manage")
                    }
                }
                if (s.toc.isNotEmpty()) {
                    Row(Modifier.padding(top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${s.toc.count { it.id in s.cached }} of ${s.toc.size} chapters offline", color = t.muted, fontSize = 14.sp,
                            modifier = Modifier.weight(1f))
                        TextButton(onClick = { env.prefs.updateChapterDesc(!desc) }) { Text(if (desc) "Newest first" else "Oldest first") }
                    }
                } else {
                    Text("This novel isn't on the phone yet. Connect once to load it.", color = t.muted, modifier = Modifier.padding(top = 16.dp))
                }
            }
            items(list, key = { it.id }) { c ->
                val st = chapterState(c, s.saved)
                Text(
                    c.label(), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
                    color = when (st) { ChapterState.READ -> t.muted; ChapterState.CURRENT -> t.accent; ChapterState.UNREAD -> t.primary },
                    fontWeight = if (st == ChapterState.UNREAD) FontWeight.Medium else FontWeight.Normal,
                    modifier = Modifier.fillMaxWidth().background(t.component).clickable { read(c.id) }
                        .semantics { if (st == ChapterState.CURRENT) selected = true }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                )
                HorizontalDivider(color = t.edge)
            }
        }
    }
}
