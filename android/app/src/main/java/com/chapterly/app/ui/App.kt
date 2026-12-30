package com.chapterly.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.auth.AuthTabIntent
import com.chapterly.app.BackgroundSync
import com.chapterly.app.BuildConfig
import com.chapterly.app.ChapterlyApp
import com.chapterly.app.ContinueWidget
import com.chapterly.app.Notifications
import com.chapterly.app.OpenTarget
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
import com.chapterly.app.net.User
import kotlinx.coroutines.channels.Channel
import com.chapterly.app.net.HttpReaderApi
import com.chapterly.app.reader.Session
import java.io.IOException


private sealed interface Screen {
    data object Loading : Screen
    data class Server(val initial: String = "", val error: String? = null) : Screen
    data class Login(val auth: AuthClient, val config: AuthConfig) : Screen
    data class Home(val auth: AuthClient) : Screen
}

@Composable
fun App(app: ChapterlyApp, target: OpenTarget?, onOpened: () -> Unit) {
    val prefs = app.prefs
    val store = app.store
    val jar = app.jar
    val scope = rememberCoroutineScope()
    var boot by remember { mutableIntStateOf(0) } // bump to re-run the start-up check
    var screen by remember { mutableStateOf<Screen>(Screen.Loading) }
    val http = remember { AuthClient.httpClient(jar) { jar.clear(); boot++ } }
    val devicePrefs = remember { DevicePrefs(prefs) }
    var live by remember { mutableStateOf<Session?>(null) } // the signed-in screens' session, stopped before any wipe

    val authTabResult = remember { Channel<AuthTabIntent.AuthResult>(Channel.CONFLATED) }
    val authTab = rememberLauncherForActivityResult(AuthTabIntent.AuthenticateUserResultContract()) { authTabResult.trySend(it) }

    /** The phone's reader data is per device, not per user: stop syncing, then delete it. */
    suspend fun wipeStore() {
        live?.stop()
        live = null
        BackgroundSync.cancel(app)
        store.wipe()
        Notifications.clearChapters(app)
        ContinueWidget.refresh(app)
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
        val auth = prefs.getString(ChapterlyApp.KEY_BASE, null)?.let(AuthClient::parseBase)?.let { AuthClient(it, http) }
        if (auth == null) {
            screen = Screen.Server(BuildConfig.DEFAULT_SERVER_URL)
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
            if (base.toString() != prefs.getString(ChapterlyApp.KEY_BASE, null)) {
                jar.clear() // never send one server's cookies to another
                wipeStore() // nor show (or PUT) its chapters and progress: ids collide across servers
            }
            prefs.edit { putString(ChapterlyApp.KEY_BASE, base.toString()) }
            toLogin(AuthClient(base, http))
        }
        is Screen.Login -> LoginScreen(
            config = s.config,
            host = s.auth.base.host,
            onPassword = { email, password -> s.auth.signInPassword(email, password)?.also { enter(s.auth, it) } != null },
            onSso = {
                val idp = s.auth.startOidc()
                if (!openAuthTab(app, authTab, idp, s.auth.base)) "Signing in needs an up-to-date Chrome on this phone."
                else authTabResult.receive().let { result ->
                    if (result.resultCode == AuthTabIntent.RESULT_CANCELED) null
                    else s.auth.finishOidc(result.resultUri?.toString()).let { user ->
                        if (user == null) SIGN_IN_FAILED else { enter(s.auth, user); null }
                    }
                }
            },
            onChangeServer = { screen = Screen.Server(s.auth.base.toString()) },
        )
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
            LaunchedEffect(env) {
                BackgroundSync.schedule(app)
                env.session.rev.collect { ContinueWidget.refresh(app) } // after every sync and on leaving the reader
            }
            LaunchedEffect(env, target) {
                if (target != null) {
                    env.open(target)
                    onOpened()
                }
            }
            AskNotifications(prefs)
            Shell(env)
        }
    }
}

/** Android 13+ needs a yes before "new chapters" can be shown. Asked once, after the first sign-in. */
@Composable
private fun AskNotifications(prefs: SharedPreferences) {
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT < 33 || prefs.getBoolean("notifications_asked", false)) return@LaunchedEffect
        prefs.edit { putBoolean("notifications_asked", true) }
        ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
