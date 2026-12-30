package com.chapterly.app.ui

import android.content.Context
import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import androidx.browser.auth.AuthTabIntent
import androidx.browser.customtabs.CustomTabsClient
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
import androidx.core.net.toUri
import com.chapterly.app.net.AuthClient
import com.chapterly.app.net.AuthConfig
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import java.io.IOException

internal const val SIGN_IN_FAILED = "Sign-in failed." // one message for every failure, as web LoginForm (security.md #5)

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
    onPassword: suspend (String, String) -> Boolean,
    onSso: suspend () -> String?, // what went wrong; null = signed in or the user closed the tab
    onChangeServer: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var ssoLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val oidcName = config.oidcName

    // common-tech tech-standard/sso-loading-state.md: busy until the browser tab returns.
    fun sso() {
        if (ssoLoading) return
        ssoLoading = true
        error = null
        scope.launch {
            error = try { onSso() } catch (_: IOException) { SIGN_IN_FAILED }
            ssoLoading = false
        }
    }

    fun submit() {
        if (loading || ssoLoading || email.isBlank() || password.isEmpty()) return
        loading = true
        error = null
        scope.launch {
            val ok = try { onPassword(email.trim(), password) } catch (_: IOException) { false }
            if (!ok) { loading = false; error = SIGN_IN_FAILED }
        }
    }

    Centered {
        ErrorText(error)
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
 * Opens the IdP in the browser's Auth Tab, where passkeys work (in a WebView they carry an app origin the IdP refuses).
 * The browser returns the callback address only to an app listed in the server's /.well-known/assetlinks.json.
 * False when no installed browser supports it.
 */
fun openAuthTab(context: Context, launcher: ActivityResultLauncher<Intent>, idp: HttpUrl, server: HttpUrl): Boolean {
    val browser = listOfNotNull(CustomTabsClient.getPackageName(context, null), "com.android.chrome")
        .firstOrNull { CustomTabsClient.isAuthTabSupported(context, it) } ?: return false
    AuthTabIntent.Builder().build().apply { intent.setPackage(browser) }
        .launch(launcher, idp.toString().toUri(), server.host, AuthClient.OIDC_CALLBACK)
    return true
}
