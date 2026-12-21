package com.chapterly.app.ui

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.edit
import com.chapterly.app.net.AuthClient
import com.chapterly.app.net.AuthConfig
import com.chapterly.app.net.PersistentCookieJar
import com.chapterly.app.net.User
import kotlinx.coroutines.launch
import com.chapterly.app.net.HttpReaderApi
import com.chapterly.app.data.SqliteStore
import com.chapterly.app.reader.Session
import java.io.IOException

private const val KEY_BASE = "base_url"
private const val KEY_COOKIES = "cookies"

private sealed interface Screen {
    data object Loading : Screen
    data class Server(val initial: String = "", val error: String? = null) : Screen
    data class Login(val auth: AuthClient, val config: AuthConfig, val failed: Boolean = false) : Screen
    data class Sso(val auth: AuthClient, val config: AuthConfig, val csrf: String) : Screen
    data class Home(val auth: AuthClient) : Screen
}

@Composable
fun App(prefs: SharedPreferences, store: SqliteStore) {
    val scope = rememberCoroutineScope()
    var boot by remember { mutableIntStateOf(0) } // bump to re-run the start-up check
    var screen by remember { mutableStateOf<Screen>(Screen.Loading) }
    val jar = remember {
        PersistentCookieJar(
            load = { prefs.getStringSet(KEY_COOKIES, emptySet()).orEmpty() },
            save = { prefs.edit { putStringSet(KEY_COOKIES, it) } },
        )
    }
    val http = remember { AuthClient.httpClient(jar) { jar.clear(); boot++ } }
    val devicePrefs = remember { DevicePrefs(prefs) }
    var live by remember { mutableStateOf<Session?>(null) } // the signed-in screens' session, stopped before any wipe

    /** The phone's reader data is per device, not per user: stop syncing, then delete it. */
    suspend fun wipeStore() {
        live?.stop()
        live = null
        store.wipe()
    }

    /** Signed in: another account than the one cached here must not see its library, progress or account. */
    suspend fun enter(auth: AuthClient, user: User) {
        val cached = store.getAccount()?.email
        if (cached != null && !cached.equals(user.email, ignoreCase = true)) wipeStore()
        screen = Screen.Home(auth)
    }

    suspend fun toLogin(auth: AuthClient) {
        screen = try {
            Screen.Login(auth, auth.config())
        } catch (_: IOException) {
            Screen.Server(auth.base.toString(), "Can't reach the server.")
        }
    }

    LaunchedEffect(boot) {
        val auth = prefs.getString(KEY_BASE, null)?.let(AuthClient::parseBase)?.let { AuthClient(it, http) }
        if (auth == null) {
            screen = Screen.Server()
            return@LaunchedEffect
        }
        screen = Screen.Loading
        screen = try {
            if (auth.session() != null) Screen.Home(auth) else Screen.Login(auth, auth.config())
        } catch (_: IOException) {
            // Server unreachable: with a session and a library on the phone, read offline (sync retries later).
            if (jar.loadForRequest(auth.base).isNotEmpty() && store.getLibrary() != null) Screen.Home(auth)
            else Screen.Server(auth.base.toString(), "Can't reach the server.")
        }
    }

    when (val s = screen) {
        Screen.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is Screen.Server -> ServerScreen(s.initial, s.error) { base ->
            if (base.toString() != prefs.getString(KEY_BASE, null)) {
                jar.clear() // never send one server's cookies to another
                wipeStore() // nor show (or PUT) its chapters and progress: ids collide across servers
            }
            prefs.edit { putString(KEY_BASE, base.toString()) }
            toLogin(AuthClient(base, http))
        }
        is Screen.Login -> LoginScreen(
            config = s.config,
            host = s.auth.base.host,
            initialError = s.failed,
            onPassword = { email, password -> s.auth.signInPassword(email, password)?.also { enter(s.auth, it) } != null },
            onSso = { screen = Screen.Sso(s.auth, s.config, s.auth.csrf()) },
            onChangeServer = { screen = Screen.Server(s.auth.base.toString()) },
        )
        is Screen.Sso -> SsoScreen(s.auth, jar, s.csrf, s.config.oidcName ?: "SSO",
            onCancel = { screen = Screen.Login(s.auth, s.config) }) { user ->
            if (user != null) scope.launch { enter(s.auth, user) } else screen = Screen.Login(s.auth, s.config, failed = true)
        }
        is Screen.Home -> {
            val env = remember(s.auth) {
                val api = HttpReaderApi(s.auth.base, http)
                // A 401 (expired/revoked session) keeps the store: the same user usually signs back in; enter() handles another.
                val session = Session(store, api, scope, uid = { s.auth.uid(jar) }, onSignedOut = { jar.clear(); boot++ })
                live = session
                Env(session, api, devicePrefs, Nav()) {
                    try { s.auth.signOut() } catch (_: IOException) { } // offline: the local wipe below still signs us out
                    wipeStore() // per device, not per user: the next account must not see this one's data
                    jar.clear()
                    toLogin(s.auth)
                }
            }
            DisposableEffect(env) { onDispose { env.session.close() } }
            Shell(env)
        }
    }
}
