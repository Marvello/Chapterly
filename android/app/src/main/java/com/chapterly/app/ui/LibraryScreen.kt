package com.chapterly.app.ui

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chapterly.app.reader.BadRequestException
import com.chapterly.app.reader.LibraryFilter
import com.chapterly.app.reader.LibraryNovel
import com.chapterly.app.reader.LibrarySort
import com.chapterly.app.reader.Status
import com.chapterly.app.reader.displayTitle
import com.chapterly.app.reader.fetchedPct
import com.chapterly.app.reader.novelStatus
import com.chapterly.app.reader.queryLibrary
import com.chapterly.app.reader.relativeTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException

@Composable
fun StatusBadge(s: Status) {
    val t = LocalTokens.current
    val c = when (s) { Status.ERROR -> t.critical; Status.CHECKING, Status.FETCHING_INFO -> t.accent; else -> t.muted }
    val edge = if (s == Status.ACTIVE || s == Status.PAUSED) t.edge else c
    Text(s.label.lowercase(), color = c, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.border(1.dp, edge, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 1.dp))
}

/** A labelled dropdown (sort, filter, interval, series status). */
@Composable
fun <T> Picker(label: String, options: List<T>, selected: T, text: (T) -> String, onPick: (T) -> Unit, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, enabled = enabled) { Text("$label: ${text(selected)}") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(text(o)) }, onClick = { open = false; onPick(o) }) }
        }
    }
}

/** The library from the phone's cached copy; offline it hides what needs the server (add, check, status). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(env: Env) {
    val t = LocalTokens.current
    val scope = rememberCoroutineScope()
    val all = rememberLibrary(env)
    val online by env.session.online.collectAsState()
    var q by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(LibrarySort.NEW) }
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
    var adding by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    val posters = env.prefs.libraryView == "posters"

    // While the worker is fetching something, refresh every 10 s (web: LibraryView busy interval).
    val busy = all.orEmpty().any { novelStatus(it) in setOf(Status.FETCHING_INFO, Status.CHECKING) }
    LaunchedEffect(busy, online) {
        while (busy && online) { delay(10_000); env.session.sync() }
    }

    val novels = all?.let { queryLibrary(it, sort, filter, q) }.orEmpty()
    fun open(n: LibraryNovel) = env.nav.push(Route.Novel(n.id))

    if (adding) {
        AddNovelDialog(env, onClose = { adding = false })
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { refreshing = true; scope.launch { env.session.syncNow(); refreshing = false } },
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyVerticalGrid(
            columns = if (posters) GridCells.Adaptive(96.dp) else GridCells.Fixed(1),
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Library", style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Serif, modifier = Modifier.weight(1f))
                        if (online && !all.isNullOrEmpty()) {
                            IconButton(onClick = { scope.launch { runCatching { env.manage.checkAll() }; env.session.sync() } }) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Check every active novel for new chapters now")
                            }
                        }
                        if (online) IconButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, contentDescription = "Add novel") }
                    }
                    StatusLines(env, "Offline: showing the novels saved on this device.")
                    when {
                        all == null -> Unit
                        all.isEmpty() -> Text(if (online) "No novels yet. Tap + and paste a novel's table-of-contents URL."
                            else "Nothing saved on this device yet. Connect once to load your library.", color = t.muted)
                        else -> {
                            OutlinedTextField(q, { q = it }, label = { Text("Search title or author") }, singleLine = true,
                                modifier = Modifier.fillMaxWidth())
                            FlowRow {
                                Picker("Sort", LibrarySort.entries, sort, { it.label }, { sort = it })
                                Picker("Show", LibraryFilter.entries, filter, { it.label }, { filter = it })
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (novels.size == all.size) "${all.size} novel${if (all.size == 1) "" else "s"}"
                                    else "${novels.size} of ${all.size} novels", color = t.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                TextButton(onClick = { env.prefs.updateLibraryView(if (posters) "list" else "posters") }) {
                                    Text(if (posters) "List view" else "Poster view")
                                }
                            }
                            if (novels.isEmpty()) Text("No novels match.", color = t.muted)
                        }
                    }
                }
            }
            items(novels, key = { it.id }) { n -> if (posters) Poster(n, online) { open(n) } else NovelCard(n, online) { open(n) } }
            item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun Poster(n: LibraryNovel, online: Boolean, onClick: () -> Unit) {
    val t = LocalTokens.current
    Column(Modifier.clickable(onClick = onClick)) {
        Box {
            Cover(n.coverUrl, displayTitle(n), Modifier.fillMaxWidth().aspectRatio(2f / 3f), fontSize = 11)
            if ((n.unread ?: 0) > 0) Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) { Pill("${n.unread}") }
        }
        Text(displayTitle(n), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, lineHeight = 16.sp,
            fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp))
        if (online && novelStatus(n) != Status.ACTIVE) StatusBadge(novelStatus(n))
        else Text("${n.chaptersFetched}/${n.chaptersTotal}", fontSize = 12.sp, color = t.muted)
    }
}

/** One library row (web components/NovelRow.tsx); offline hides what is stale without the server. */
@Composable
private fun NovelCard(n: LibraryNovel, online: Boolean, onClick: () -> Unit) {
    val t = LocalTokens.current
    Row(
        Modifier.fillMaxWidth().background(t.component, RoundedCornerShape(12.dp)).border(1.dp, t.edge, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(12.dp),
    ) {
        Cover(n.coverUrl, displayTitle(n), Modifier.width(56.dp).height(80.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(displayTitle(n), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (n.chaptersNew > 0) Text(" •", color = t.accent, modifier = Modifier.semantics {
                    contentDescription = "${n.chaptersNew} new chapter${if (n.chaptersNew == 1) "" else "s"}"
                })
                if (online) StatusBadge(novelStatus(n))
            }
            n.author?.let { Text(it, color = t.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (online && n.lastError != null) Text(n.lastError, color = t.critical, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            n.description?.let { Text(it, color = t.secondary, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                if ((n.unread ?: 0) > 0) Pill("${n.unread} unread")
                Text("${n.chaptersFetched}/${n.chaptersTotal} chapters", fontSize = 12.sp, color = t.muted)
                if (online && n.chaptersFailing > 0) Text("${n.chaptersFailing} failing", fontSize = 12.sp, color = t.critical)
                if (n.seriesStatus != "ongoing") Text(n.seriesStatus, fontSize = 12.sp, color = t.muted)
            }
            if (online) Text("checked ${relativeTime(n.lastCheckedAt)}", fontSize = 12.sp, color = t.muted)
            if (n.chaptersFetched < n.chaptersTotal) {
                LinearProgressIndicator(progress = { fetchedPct(n) / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    color = t.accent, trackColor = t.edge, drawStopIndicator = {})
            }
        }
    }
}

/** Add a novel by its table-of-contents URL (web components/AddNovelForm.tsx). An existing one opens instead. */
@Composable
fun AddNovelDialog(env: Env, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun submit() {
        if (busy || url.isBlank()) return
        busy = true
        error = null
        scope.launch {
            try {
                val id = env.manage.addNovel(url.trim())
                env.session.syncNow()
                onClose()
                env.nav.push(Route.Novel(id))
            } catch (e: BadRequestException) {
                error = e.message
            } catch (_: IOException) {
                error = "Couldn't reach the server."
            }
            busy = false
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Add novel") },
        text = {
            Column {
                OutlinedTextField(url, { url = it }, label = { Text("Novel page URL") }, singleLine = true, enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }), modifier = Modifier.fillMaxWidth())
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        },
        confirmButton = { Button(onClick = ::submit, enabled = !busy && url.isNotBlank()) { Text(if (busy) "Adding…" else "Add") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
