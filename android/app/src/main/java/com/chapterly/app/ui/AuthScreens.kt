package com.chapterly.app.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.chapterly.app.net.AuthClient
import com.chapterly.app.net.AuthConfig
import com.chapterly.app.net.PersistentCookieJar
import com.chapterly.app.net.User
import kotlinx.coroutines.launch
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.net.URLEncoder

private const val SIGN_IN_FAILED = "Sign-in failed." // one message for every failure, as web LoginForm (security.md #5)

@Composable
private fun Centered(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 400.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Chapterly", style = MaterialTheme.typography.headlineSmall)
            content()
        }
    }
}

@Composable
private fun ErrorText(text: String?) {
    if (text != null) {
        Text(text, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
fun ServerScreen(initial: String, initialError: String?, onServer: suspend (HttpUrl) -> Unit) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf(initialError) }
    var busy by remember { mutableStateOf(false) }

    fun submit() {
        val base = AuthClient.parseBase(input)
        if (base == null) {
            error = "Enter an https:// address."
            return
        }
        busy = true
        error = null
        scope.launch {
            val ok = try { AuthClient(base, okhttp3.OkHttpClient()).health() } catch (_: IOException) { false }
            if (ok) onServer(base) else error = "No Chapterly server answers at that address."
            busy = false
        }
    }

    Centered {
        Text("Server address", style = MaterialTheme.typography.titleMedium)
        ErrorText(error)
        OutlinedTextField(
            value = input, onValueChange = { input = it }, singleLine = true, enabled = !busy,
            placeholder = { Text("chapterly.example.com") }, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { submit() }),
        )
        Button(onClick = ::submit, enabled = !busy && input.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text(if (busy) "Checking…" else "Continue")
        }
    }
}

@Composable
fun LoginScreen(
    config: AuthConfig,
    host: String,
    initialError: Boolean,
    onPassword: suspend (String, String) -> Boolean,
    onSso: suspend () -> Unit,
    onChangeServer: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var ssoLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(initialError) }
    val oidcName = config.oidcName

    // common-tech tech-standard/sso-loading-state.md: busy until we leave for the IdP; reset on error.
    fun sso() {
        if (ssoLoading) return
        ssoLoading = true
        error = false
        scope.launch {
            try { onSso() } catch (_: IOException) { ssoLoading = false; error = true }
        }
    }

    fun submit() {
        if (loading || ssoLoading || email.isBlank() || password.isEmpty()) return
        loading = true
        error = false
        scope.launch {
            val ok = try { onPassword(email.trim(), password) } catch (_: IOException) { false }
            if (!ok) { loading = false; error = true }
        }
    }

    Centered {
        ErrorText(if (error) SIGN_IN_FAILED else null)
        if (oidcName != null) {
            Button(onClick = ::sso, enabled = !loading && !ssoLoading, modifier = Modifier.fillMaxWidth()) {
                if (ssoLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(8.dp))
                        Text("Redirecting to $oidcName…")
                    }
                } else Text("Sign in with $oidcName")
            }
        }
        if (oidcName != null && config.passwordLogin) {
            Text("or", style = MaterialTheme.typography.bodySmall, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
        if (config.passwordLogin) {
            OutlinedTextField(
                value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            )
            OutlinedTextField(
                value = password, onValueChange = { password = it }, label = { Text("Password") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { submit() }),
            )
            val enabled = !loading && !ssoLoading
            val label = if (loading) "Signing in…" else "Sign in"
            if (oidcName != null) {
                OutlinedButton(onClick = ::submit, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(label) }
            } else {
                Button(onClick = ::submit, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(label) }
            }
        }
        TextButton(onClick = onChangeServer, enabled = !loading && !ssoLoading, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Server: $host")
        }
    }
}

/**
 * OIDC in a WebView: post the Auth.js sign-in form (csrf cookie copied in from the app's jar), let the
 * IdP run, and stop as soon as the browser comes back to the Chapterly origin. Then copy the cookies
 * back into the jar and ask /api/auth/session, which also re-sets the session cookie with its expiry.
 */
@SuppressLint("SetJavaScriptEnabled") // the IdP's login pages need JS; no JS bridge is exposed
@Composable
fun SsoScreen(auth: AuthClient, jar: PersistentCookieJar, csrf: String, idpName: String, onCancel: () -> Unit, onDone: (User?) -> Unit) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var finished by remember { mutableStateOf(false) }
    val cookies = CookieManager.getInstance()

    fun finish(url: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        if (finished || u.host != auth.base.host || u.encodedPath.startsWith("/api/auth/")) return false
        finished = true
        val back = u.encodedPath != "/login" // Auth.js sends failures to pages.error = /login?error=…
        val secure = if (auth.base.isHttps) "; Secure" else ""
        val pairs = cookies.getCookie(auth.base.toString()).orEmpty().split("; ").filter { '=' in it }
        jar.add(auth.base, pairs.mapNotNull { Cookie.parse(auth.base, "$it; Path=/; HttpOnly$secure") })
        cookies.removeAllCookies(null) // the jar owns them from here
        scope.launch { onDone(if (back) try { auth.session() } catch (_: IOException) { null } else null) }
        return true
    }

    BackHandler { cookies.removeAllCookies(null); onCancel() }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Text("Sign in with $idpName", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
            WebView(ctx).apply {
                // Without this WebView assumes WRAP_CONTENT and lays pages out at zero viewport height: authentik (100dvh) is blank.
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true // authentik's login page crashes (blank) when localStorage is null
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                        finish(request.url.toString())

                    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                        loading = true
                        if (finish(url)) view.stopLoading()
                    }

                    override fun onPageFinished(view: WebView, url: String) { loading = false }
                }
                val body = "csrfToken=${enc(csrf)}&callbackUrl=${enc(auth.base.toString())}"
                // The clear is async: copy the csrf cookie in and post only once it's done, or the clear can eat the copy.
                cookies.removeAllCookies {
                    jar.loadForRequest(auth.base).forEach { cookies.setCookie(auth.base.toString(), it.toString()) }
                    cookies.flush()
                    postUrl(auth.url("/api/auth/signin/oidc").toString(), body.toByteArray())
                }
            }
        })
    }
}

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
