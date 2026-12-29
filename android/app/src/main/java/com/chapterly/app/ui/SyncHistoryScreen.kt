package com.chapterly.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chapterly.app.reader.SyncRun
import com.chapterly.app.reader.relativeTime

/** The last syncs, newest first: when, by whom, and what went wrong. */
@Composable
fun SyncHistoryScreen(env: Env) {
    val t = LocalTokens.current
    val rev by env.session.rev.collectAsState()
    var runs by remember { mutableStateOf<List<SyncRun>?>(null) }
    LaunchedEffect(rev) { runs = env.session.store.runs() }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        BackBar("Account") { env.nav.pop() }
        HorizontalDivider(color = t.edge)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item {
                Text("Sync history", style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Serif,
                    modifier = Modifier.padding(vertical = 16.dp))
                if (runs?.isEmpty() == true) Text("No syncs yet.", color = t.muted)
            }
            items(runs.orEmpty()) { r ->
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Text("${relativeTime(r.at)} · ${if (r.background) "in the background" else "in the app"}", fontSize = 14.sp)
                    Text(r.problem ?: if (r.downloaded == 0) "Up to date" else "${r.downloaded} chapters downloaded",
                        fontSize = 14.sp, color = if (r.problem != null) t.warn else t.muted)
                }
                HorizontalDivider(color = t.edge)
            }
        }
    }
}
