package com.chapterly.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chapterly.app.reader.LibraryNovel
import com.chapterly.app.reader.displayTitle
import com.chapterly.app.reader.pct
import com.chapterly.app.reader.readProgress
import com.chapterly.app.reader.readingList
import com.chapterly.app.reader.relativeTime
import kotlinx.coroutines.launch
import java.io.IOException

/** Position among the fetched chapters, as the reader's top bar counts it. */
private fun position(n: LibraryNovel) = n.chaptersFetched - (n.unread ?: 0)

/** Loads the phone's library (with unsent progress) on every `rev`; null until read. */
@Composable
fun rememberLibrary(env: Env): List<LibraryNovel>? {
    val rev by env.session.rev.collectAsState()
    var all by remember { mutableStateOf<List<LibraryNovel>?>(null) }
    LaunchedEffect(rev) { all = try { env.session.library() } catch (_: Exception) { emptyList() } }
    return all
}

@Composable
fun Pill(text: String) {
    val t = LocalTokens.current
    Text(text, color = t.page, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.background(t.accent, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp))
}

@Composable
fun SectionTitle(text: String) =
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = LocalTokens.current.muted,
        modifier = Modifier.padding(top = 24.dp, bottom = 4.dp))

/** Home: the novels being read (readingList), each opening at the saved chapter; the next one as a large card. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingHomeScreen(env: Env) {
    val t = LocalTokens.current
    val scope = rememberCoroutineScope()
    val all = rememberLibrary(env)
    val online by env.session.online.collectAsState()
    val rev by env.session.rev.collectAsState()
    // Hidden here before the resync lands: id → read_at at the time, same rule as the server's.
    val hiding = remember { mutableStateMapOf<Long, String?>() }
    var refreshing by remember { mutableStateOf(false) }
    val lists = readingList(all.orEmpty().map { n -> if (hiding.containsKey(n.id)) n.copy(shelfHiddenReadAt = hiding[n.id]) else n })
    val hero = lists.unread.firstOrNull()
    val next = lists.unread.drop(1)

    fun open(n: LibraryNovel) { env.nav.push(Route.Novel(n.id)); env.nav.push(Route.Reader(n.id, n.progressChapterId!!)) }
    fun hide(n: LibraryNovel) {
        hiding[n.id] = n.readAt
        scope.launch {
            try { env.manage.novelAction(n.id, "hide"); env.session.syncNow() } catch (_: IOException) { hiding.remove(n.id) }
        }
    }

    @Composable
    fun HideButton(n: LibraryNovel, modifier: Modifier = Modifier) {
        if (online) IconButton(onClick = { hide(n) }, modifier = modifier) {
            Icon(Icons.Filled.Close, contentDescription = "Remove ${displayTitle(n)} from Reading", tint = t.muted)
        }
    }

    @Composable
    fun NovelLine(n: LibraryNovel, dim: Boolean) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable { open(n) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(n.coverUrl, displayTitle(n), Modifier.width(48.dp).height(72.dp).alpha(if (dim) 0.6f else 1f), fontSize = 8)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    // Caught up: quieter by colour and weight, not opacity (text stays ≥ 4.5:1).
                    Text(displayTitle(n), fontFamily = FontFamily.Serif, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = if (dim) t.secondary else t.primary, fontWeight = if (dim) FontWeight.Normal else FontWeight.SemiBold)
                    Text((if (dim) "Waiting for new chapters" else "Chapter ${position(n)} of ${n.chaptersFetched}") +
                        " · read ${relativeTime(n.readAt)}", fontSize = 12.sp, color = t.muted)
                }
                if ((n.unread ?: 0) > 0) Pill("${n.unread}")
            }
            HideButton(n)
        }
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { refreshing = true; scope.launch { env.session.syncNow(); refreshing = false } },
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item {
                Text("Reading", style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Serif,
                    modifier = Modifier.padding(top = 16.dp, bottom = 12.dp))
                StatusLines(env, "Offline: showing the novels saved on this device.")
                // Not during the very first sync, when the phone has no library yet.
                if (all != null && hero == null && !(rev == 0 && online && all.isEmpty())) {
                    Text(if (lists.caughtUp.isNotEmpty()) "All caught up. New chapters will show up here."
                        else "Nothing in progress yet. Start a novel from the Library.", color = t.muted)
                }
            }
            if (hero != null) item(key = "hero") {
                Box {
                    Row(
                        Modifier.fillMaxWidth().background(t.component, RoundedCornerShape(12.dp))
                            .border(1.dp, t.edge, RoundedCornerShape(12.dp)).clickable { open(hero) }.padding(16.dp),
                    ) {
                        Cover(hero.coverUrl, displayTitle(hero), Modifier.width(107.dp).height(160.dp), fontSize = 12)
                        Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(displayTitle(hero), fontFamily = FontFamily.Serif, fontSize = 20.sp, lineHeight = 24.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(end = 24.dp))
                            val p = readProgress(hero)
                            Text("Chapter ${position(hero)} of ${hero.chaptersFetched} · ${pct(p, 1)}%", fontSize = 14.sp, color = t.muted)
                            // No unread chapters = the newest one is open but not read to its end (hasMoreToRead).
                            if ((hero.unread ?: 0) > 0) Pill("${hero.unread} unread")
                            else Text("Finishing the latest chapter", fontSize = 14.sp, color = t.secondary)
                            LinearProgressIndicator(progress = { p.toFloat() }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                color = t.accent, trackColor = t.edge, drawStopIndicator = {})
                            Text("Continue", color = t.page, fontWeight = FontWeight.Medium,
                                modifier = Modifier.background(t.accent, RoundedCornerShape(8.dp)).padding(horizontal = 16.dp, vertical = 8.dp))
                        }
                    }
                    HideButton(hero, Modifier.align(Alignment.TopEnd))
                }
            }
            if (next.isNotEmpty()) {
                item { SectionTitle("Up next") }
                items(next, key = { it.id }) { NovelLine(it, false); HorizontalDivider(color = t.edge) }
            }
            if (lists.caughtUp.isNotEmpty()) {
                item { SectionTitle("Caught up") }
                items(lists.caughtUp, key = { -it.id }) { NovelLine(it, true); HorizontalDivider(color = t.edge) }
            }
            item { Spacer(Modifier.size(24.dp)) }
        }
    }
}
