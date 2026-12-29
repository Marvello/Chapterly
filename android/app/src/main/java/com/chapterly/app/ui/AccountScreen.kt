package com.chapterly.app.ui

import androidx.compose.material3.Button
import androidx.compose.ui.platform.LocalContext
import com.chapterly.app.app
import com.chapterly.app.update.UpdateState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chapterly.app.BuildConfig
import com.chapterly.app.data.SqliteStore
import com.chapterly.app.reader.Account
import com.chapterly.app.reader.Count
import com.chapterly.app.reader.fetchBacklog
import com.chapterly.app.reader.offlineStatus
import com.chapterly.app.reader.pct
import com.chapterly.app.reader.relativeTime
import com.chapterly.app.reader.workerDown
import kotlinx.coroutines.launch
import java.text.NumberFormat

private fun num(n: Int) = NumberFormat.getIntegerInstance().format(n)

/** Who's signed in, versions, worker heartbeat, and completeness on server and phone (web AccountView). The account
 * comes from the last sync (cached), so the tab still works offline; worker status and sign-out need the server. */
@Composable
fun AccountScreen(env: Env) {
    val t = LocalTokens.current
    val scope = rememberCoroutineScope()
    val rev by env.session.rev.collectAsState()
    val online by env.session.online.collectAsState()
    val library = rememberLibrary(env)
    var acct by remember { mutableStateOf<Account?>(null) }
    var phone by remember { mutableStateOf<Count?>(null) }
    var signingOut by remember { mutableStateOf(false) }
    LaunchedEffect(rev) {
        acct = env.session.store.getAccount()
        phone = runCatching { offlineStatus(env.session.store) }.getOrNull()
    }
    val bytes = (env.session.store as? SqliteStore)?.sizeBytes()

    val rows = buildList<Pair<String, String>> {
        acct?.let { a ->
            add("Name" to (a.name ?: "—"))
            add("Email" to a.email)
            add("Sign-in" to a.signIn.joinToString(", ").ifEmpty { "—" })
            add("Version" to "server ${a.version} · app ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\nBuilt ${BuildConfig.BUILD_TIME}")
            if (online) add("Worker" to if (workerDown(a.workerSeenAt, a.tickMin)) "Not running (last seen ${relativeTime(a.workerSeenAt)})"
                else "Running, seen ${relativeTime(a.workerSeenAt)}")
        }
        if (!library.isNullOrEmpty()) {
            val s = fetchBacklog(library)
            val left = s.total - s.fetched
            add("On server" to "${num(s.fetched)} of ${num(s.total)} chapters fetched (${pct(s.fetched, s.total)}%)\n" +
                (if (left > 0) "${num(left)} still to fetch" else "Nothing left to fetch") +
                (if (s.failing > 0) ", ${num(s.failing)} failing" else ""))
        }
        phone?.let { p ->
            val left = p.wanted - p.have
            add("On this phone" to (if (p.wanted > 0) "${num(p.have)} of ${num(p.wanted)} chapters saved for offline (${pct(p.have, p.wanted)}%)"
                else "Nothing to save yet: start reading or download a novel") + "\n" +
                listOfNotNull(
                    if (p.wanted > 0) (if (left > 0) "${num(left)} still to download" else "Nothing left to download") else null,
                    bytes?.let { "%.1f MB used".format(it / 1_048_576.0) },
                ).joinToString(", "))
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Account", style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Serif, modifier = Modifier.padding(bottom = 12.dp))
        StatusLines(env, "Offline: showing what this device last saw.")
        if (rows.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().background(t.component, RoundedCornerShape(12.dp)).border(1.dp, t.edge, RoundedCornerShape(12.dp))) {
                rows.forEachIndexed { i, (k, v) ->
                    if (i > 0) HorizontalDivider(color = t.edge)
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(k, color = t.muted, fontSize = 14.sp, modifier = Modifier.width(104.dp))
                        val (first, rest) = v.split("\n", limit = 2).let { it[0] to it.getOrNull(1) }
                        Column {
                            Text(first, fontSize = 14.sp, color = if (k == "Worker" && first.startsWith("Not")) t.warn else t.primary)
                            rest?.takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 14.sp, color = t.muted) }
                        }
                    }
                }
            }
        }
        val updater = LocalContext.current.app.updater
        if (updater.state != UpdateState.None) {
            Button(onClick = updater::show, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) { Text("App update available") }
        }
        BackgroundCard()
        OutlinedButton(onClick = { env.nav.push(Route.SyncHistory) }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) { Text("Sync history") }
        if (online) {
            OutlinedButton(
                onClick = { signingOut = true; scope.launch { env.signOut() } }, enabled = !signingOut,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            ) { Text(if (signingOut) "Signing out…" else "Sign out") }
        }
    }
}
