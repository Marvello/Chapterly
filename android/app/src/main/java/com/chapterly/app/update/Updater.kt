package com.chapterly.app.update

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.edit
import com.chapterly.app.BuildConfig
import com.chapterly.app.app
import com.chapterly.app.reader.apiJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

data class UpdateInfo(val version: String, val code: Int, val changelog: String, val url: String)

sealed interface UpdateState {
    data object None : UpdateState
    data class Available(val info: UpdateInfo, val error: String? = null) : UpdateState
    data class Downloading(val info: UpdateInfo, val percent: Int) : UpdateState
    data class Ready(val info: UpdateInfo, val apk: File) : UpdateState
}

@Serializable private data class Latest(val releases: List<Release> = emptyList())
@Serializable private data class Release(
    @SerialName("bundle_id") val bundleId: String = "",
    @SerialName("release_version") val version: String = "", // plain "version" is Zealot's own upload counter
    @SerialName("build_version") val code: String = "",
    @SerialName("install_url") val url: String = "",
    @SerialName("text_changelog") val changelog: String? = null,
)

/** The newest release of this very app in Zealot's `/api/apps/latest` answer, if newer than `current` and served by `endpoint` itself. */
fun parseLatest(body: String, appId: String, current: Int, endpoint: String): UpdateInfo? {
    val origin = endpoint.toHttpUrlOrNull() ?: return null
    return apiJson.decodeFromString<Latest>(body).releases
        .filter { it.bundleId == appId }
        .map { UpdateInfo(it.version.ifEmpty { it.code }, it.code.toIntOrNull() ?: 0, it.changelog.orEmpty(), it.url) }
        .filter { it.code > current }
        .filter { r -> r.url.toHttpUrlOrNull()?.let { it.scheme == origin.scheme && it.host == origin.host && it.port == origin.port } == true }
        .maxByOrNull { it.code }
}

/**
 * Updates from this flavor's Zealot channel. Off when the build has no Zealot keys (anything but a fastlane release).
 * Android itself refuses an APK that isn't signed with the installed app's key.
 */
class Updater(private val context: Context) {
    private val http = OkHttpClient.Builder().followSslRedirects(false).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var checkedAt = 0L

    var state by mutableStateOf<UpdateState>(UpdateState.None)
        private set
    /** The dialog is up. "Not now" closes it for that version; the Account tab can reopen it. */
    var open by mutableStateOf(false)
        private set

    /** The newer release, or null (none, updates off, or Zealot can't be reached). */
    suspend fun latest(): UpdateInfo? = withContext(Dispatchers.IO) {
        val url = BuildConfig.ZEALOT_ENDPOINT.toHttpUrlOrNull()?.resolve("/api/apps/latest")?.newBuilder()
            ?.addQueryParameter("channel_key", BuildConfig.ZEALOT_CHANNEL_KEY)?.build() ?: return@withContext null
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use {
                if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                parseLatest(it.body.string(), BuildConfig.APPLICATION_ID, BuildConfig.VERSION_CODE, BuildConfig.ZEALOT_ENDPOINT)
            }
        } catch (e: Exception) { // offline, or not Zealot's JSON: never the reader's problem
            if (e is CancellationException) throw e
            Log.w("Updater", "check failed: ${e.message}")
            null
        }
    }

    /** On opening the app, at most every 6 hours. */
    fun check() {
        val now = System.currentTimeMillis()
        if (now - checkedAt < 6 * 3_600_000L || state is UpdateState.Downloading || state is UpdateState.Ready) return
        checkedAt = now
        scope.launch {
            val info = latest() ?: return@launch
            state = UpdateState.Available(info)
            open = context.app.prefs.getInt(KEY_DISMISSED, 0) < info.code
        }
    }

    fun show() { open = true }

    fun dismiss() {
        open = false
        val info = when (val s = state) {
            is UpdateState.Available -> s.info
            is UpdateState.Downloading -> s.info.also { cancel() }
            is UpdateState.Ready -> s.info
            UpdateState.None -> return
        }
        context.app.prefs.edit { putInt(KEY_DISMISSED, info.code) }
    }

    fun download() {
        val info = (state as? UpdateState.Available)?.info ?: return
        state = UpdateState.Downloading(info, 0)
        job = scope.launch {
            state = try {
                UpdateState.Ready(info, fetch(info))
            } catch (e: IOException) {
                Log.w("Updater", "download failed: ${e.message}")
                UpdateState.Available(info, "The download failed. Check your connection and try again.")
            }
        }
    }

    fun cancel() {
        job?.cancel()
        (state as? UpdateState.Downloading)?.let { state = UpdateState.Available(it.info) }
    }

    private suspend fun fetch(info: UpdateInfo): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() } // earlier versions' APKs too
        val apk = File(dir, "chapterly-${info.code}.apk")
        http.newCall(Request.Builder().url(info.url).build()).execute().use { res ->
            if (!res.isSuccessful) throw IOException("HTTP ${res.code}")
            val total = res.body.contentLength()
            val source = res.body.byteStream()
            apk.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    ensureActive()
                    val n = source.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    val percent = if (total > 0) (done * 100 / total).toInt() else 0
                    withContext(Dispatchers.Main) {
                        if ((state as? UpdateState.Downloading)?.percent != percent) state = UpdateState.Downloading(info, percent)
                    }
                }
            }
        }
        apk
    }

    /** Hands the APK to the system installer, which asks the user (and, the first time, for permission to install). */
    fun install() {
        val ready = state as? UpdateState.Ready ?: return
        if (!ready.apk.exists()) { // the system may clear the cache
            state = UpdateState.Available(ready.info, "The downloaded file is gone. Download it again.")
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", ready.apk)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private companion object { const val KEY_DISMISSED = "update_dismissed" }
}
