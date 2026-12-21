package com.chapterly.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chapterly.app.reader.Account
import com.chapterly.app.reader.INTERVALS
import com.chapterly.app.reader.LibraryNovel
import com.chapterly.app.reader.Problems
import com.chapterly.app.reader.SERIES_STATUSES
import com.chapterly.app.reader.Status
import com.chapterly.app.reader.chapterLabel
import com.chapterly.app.reader.displayTitle
import com.chapterly.app.reader.isChecking
import com.chapterly.app.reader.isSeriesDone
import com.chapterly.app.reader.nextCheckAt
import com.chapterly.app.reader.nextCheckLabel
import com.chapterly.app.reader.novelStatus
import com.chapterly.app.reader.relativeTime
import com.chapterly.app.reader.workerDown
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException

/** The novel's management page (web app/novels/[id]/page.tsx); online only, every button is a server call. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ManageScreen(env: Env, novelId: Long) {
    val t = LocalTokens.current
    val scope = rememberCoroutineScope()
    val rev by env.session.rev.collectAsState()
    var novel by remember { mutableStateOf<LibraryNovel?>(null) }
    var account by remember { mutableStateOf<Account?>(null) }
    var problems by remember { mutableStateOf<Problems?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val uri = LocalUriHandler.current

    LaunchedEffect(novelId, rev) {
        novel = env.session.store.getLibrary()?.find { it.id == novelId }
        account = env.session.store.getAccount()
        problems = try { env.manage.problems(novelId) } catch (_: IOException) { problems }
    }
    val n = novel ?: return
    val status = novelStatus(n)
    // While the worker is on it, refresh every 10 s (web: AutoRefresh).
    LaunchedEffect(status) {
        while (status == Status.CHECKING || status == Status.FETCHING_INFO) { delay(10_000); env.session.syncNow() }
    }

    fun act(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { action(); env.session.syncNow() } catch (e: IOException) { error = e.message ?: "Couldn't reach the server." }
            busy = false
        }
    }
    fun novelAction(name: String, value: JsonPrimitive? = null) = act { env.manage.novelAction(novelId, name, value) }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        BackBar(displayTitle(n)) { env.nav.pop() }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            account?.let { a ->
                if (workerDown(a.workerSeenAt, a.tickMin)) {
                    Text("Worker not running (last seen ${relativeTime(a.workerSeenAt)}): no checks or downloads until it's back.",
                        color = t.critical, modifier = Modifier.border(1.dp, t.critical, RoundedCornerShape(12.dp)).padding(12.dp))
                }
            }
            Row {
                Cover(n.coverUrl, displayTitle(n), Modifier.width(96.dp).height(144.dp), fontSize = 13)
                Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(displayTitle(n), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    StatusBadge(status)
                    n.author?.let { Text(it, color = t.muted) }
                    Text(n.parser ?: "parser pending", color = t.muted, fontSize = 14.sp)
                    TextButton(onClick = { uri.openUri(n.tocUrl) }) { Text("Open source page") }
                    val next = nextCheckAt(n)
                    Text("Checked ${relativeTime(n.lastCheckedAt)}" + when {
                        n.status != "active" || isChecking(n) -> ""
                        isSeriesDone(n) -> " · no more checks — completed"
                        next != null -> " · ${nextCheckLabel(next)}" + if (n.seriesStatus == "dropped") " (dropped: weekly at most)" else ""
                        else -> ""
                    }, color = t.muted, fontSize = 14.sp)
                    n.epubPath?.let { Text(it, color = t.muted, fontSize = 12.sp) }
                }
            }
            error?.let { Text(it, color = t.critical, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (n.status == "active") OutlinedButton(onClick = { novelAction("check") }, enabled = !busy && !isChecking(n)) { Text("Check now") }
                OutlinedButton(onClick = { novelAction(if (n.status == "paused") "resume" else "pause") }, enabled = !busy) {
                    Text(if (n.status == "paused") "Resume" else "Pause")
                }
            }
            Picker("Check", INTERVALS.map { it.first }, n.checkIntervalMin,
                { m -> INTERVALS.firstOrNull { it.first == m }?.second ?: "$m min" },
                { novelAction("interval", JsonPrimitive(it)) }, enabled = !busy)
            Picker("Series", SERIES_STATUSES.map { it.first }, n.seriesStatus,
                { s -> SERIES_STATUSES.first { it.first == s }.second +
                    if (s != n.seriesStatus) "" else if (n.seriesStatusManual == 1) " (set by you)" else " (from site)" },
                { novelAction("series", JsonPrimitive(it)) }, enabled = !busy)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Build EPUB", modifier = Modifier.weight(1f))
                Switch(checked = n.epubEnabled == 1, enabled = !busy, onCheckedChange = { novelAction("epub", JsonPrimitive(it)) })
            }

            val p = problems
            if (n.lastError != null || (p != null && p.failing.isNotEmpty())) {
                Column(
                    Modifier.fillMaxWidth().border(1.dp, t.critical, RoundedCornerShape(12.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Problems", color = t.critical, fontWeight = FontWeight.Medium)
                    n.lastError?.let { Text(it, color = t.secondary, fontSize = 14.sp) }
                    p?.failing?.forEach { c ->
                        Text("${c.title?.takeIf { it.isNotEmpty() } ?: chapterLabel(null, c.idx)} — ${c.error} (${c.attempts}/${p.maxAttempts}, " +
                            (if (c.attempts >= p.maxAttempts) "gave up" else "retry ${relativeTime(c.retryAt)}") + ")", fontSize = 14.sp)
                    }
                    if (!p?.failing.isNullOrEmpty()) OutlinedButton(onClick = { novelAction("retry") }, enabled = !busy) { Text("Retry failed chapters") }
                }
            }

            Button(onClick = { confirmDelete = true }, enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = t.critical, contentColor = t.page)) { Text("Delete novel") }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${displayTitle(n)}?") },
            text = { Text("Removes the novel, its chapters and everyone's reading progress from the server. An EPUB already built stays on disk.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    act {
                        env.manage.deleteNovel(novelId)
                        env.session.store.deleteNovel(novelId)
                        // leaving cancels this screen's sync, so drop the row from the cached library ourselves
                        env.session.store.run { setLibrary(getLibrary().orEmpty().filter { it.id != novelId }) }
                        env.nav.tab(Tab.LIBRARY)
                    }
                }) { Text("Delete", color = t.critical) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
