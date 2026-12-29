package com.chapterly.app.ui

import androidx.compose.runtime.key
import com.chapterly.app.OpenTarget
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.chapterly.app.net.HttpReaderApi
import com.chapterly.app.reader.Session

enum class Tab(val label: String) { READING("Reading"), LIBRARY("Library"), ACCOUNT("Account") }

sealed interface Route {
    data class Tabs(val tab: Tab) : Route
    data class Novel(val id: Long) : Route
    data class Reader(val novelId: Long, val chapterId: Long) : Route
    data class Manage(val id: Long) : Route
    data object SyncHistory : Route
}

/** In-app back stack (web: query-string views). The tab a novel was opened from is where its back bar returns. */
class Nav {
    val stack = mutableStateListOf<Route>(Route.Tabs(Tab.READING))
    var lastTab by mutableStateOf(Tab.READING)
        private set

    val top get() = stack.last()
    fun push(r: Route) { stack += r }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun tab(t: Tab) {
        lastTab = t
        stack.clear()
        stack += Route.Tabs(t)
    }
    /** Back to the novel page, dropping the reader (and anything above). */
    fun popTo(r: Route) { while (stack.size > 1 && stack.last() != r) pop() }
}

/** Everything the signed-in screens share. */
class Env(val session: Session, val manage: HttpReaderApi, val prefs: DevicePrefs, val nav: Nav, val signOut: suspend () -> Unit) {
    /** From a notification or the widget. A novel this account doesn't have, or the one being read, changes nothing. */
    suspend fun open(target: OpenTarget) {
        val novel = session.library().find { it.id == target.novelId } ?: return
        if ((nav.top as? Route.Reader)?.novelId == novel.id) return
        nav.tab(Tab.READING)
        nav.push(Route.Novel(novel.id))
        if (target.read) novel.progressChapterId?.let { nav.push(Route.Reader(novel.id, it)) }
    }
}

@Composable
fun Shell(env: Env) {
    val session = env.session
    val nav = env.nav
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    // Sync on start/return to the app (web: visibilitychange) and when a network comes back (web: "online").
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_START) session.sync() }
        lifecycle.addObserver(obs)
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { android.os.Handler(context.mainLooper).post { session.sync() } }
        }
        cm.registerDefaultNetworkCallback(cb)
        onDispose {
            lifecycle.removeObserver(obs)
            cm.unregisterNetworkCallback(cb)
        }
    }
    BackHandler(enabled = nav.stack.size > 1) { nav.pop() }

    when (val r = nav.top) {
        // Keyed: a notification can swap one novel for another in place, and the reader's state must not carry over.
        is Route.Reader -> key(r) { ReaderScreen(env, r.novelId, r.chapterId) }
        is Route.Novel -> key(r) { NovelScreen(env, r.id) }
        Route.SyncHistory -> SyncHistoryScreen(env)
        is Route.Manage -> ManageScreen(env, r.id)
        is Route.Tabs -> Scaffold(
            bottomBar = {
                NavigationBar {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = r.tab == t, onClick = { nav.tab(t) }, label = { Text(t.label) },
                            icon = {
                                Icon(when (t) {
                                    Tab.READING -> Icons.Filled.Home
                                    Tab.LIBRARY -> @Suppress("DEPRECATION") Icons.Filled.List
                                    Tab.ACCOUNT -> Icons.Filled.AccountCircle
                                }, contentDescription = null)
                            },
                        )
                    }
                }
            },
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                when (r.tab) {
                    Tab.READING -> ReadingHomeScreen(env)
                    Tab.LIBRARY -> LibraryScreen(env)
                    Tab.ACCOUNT -> AccountScreen(env)
                }
            }
        }
    }
}

/** Offline line + sync notice shown at the top of the tabs. */
@Composable
fun StatusLines(env: Env, offlineText: String) {
    val online by env.session.online.collectAsState()
    val notice by env.session.notice.collectAsState()
    val t = LocalTokens.current
    Column {
        if (!online) Text(offlineText, color = t.muted, modifier = Modifier.padding(bottom = 8.dp))
        notice?.let {
            Text(it, color = t.warn, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                .border(1.dp, t.warn, RoundedCornerShape(8.dp)).padding(PaddingValues(12.dp, 8.dp)))
        }
    }
}
