package com.chapterly.app

import android.content.Context
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.chapterly.app.net.AuthClient
import com.chapterly.app.net.HttpReaderApi
import com.chapterly.app.reader.loggedSync
import com.chapterly.app.reader.newChapters
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Every 4 hours, app closed or not: sends unsent progress, downloads new chapters and says so; also looks for an app update. */
class BackgroundSync(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        notifyUpdate(app)

        val base = app.prefs.getString(ChapterlyApp.KEY_BASE, null)?.let(AuthClient::parseBase) ?: return Result.success()
        if (app.jar.loadForRequest(base).isEmpty()) return Result.success() // signed out
        // A 401 only ends this run: the app itself moves to the sign-in screen when it is next opened.
        val api = HttpReaderApi(base, AuthClient.httpClient(app.jar) { })
        val before = app.store.getLibrary().orEmpty()
        return try {
            loggedSync(app.store, api, background = true)
            Notifications.newChapters(app, newChapters(before, app.store.getLibrary().orEmpty()))
            ContinueWidget.refresh(app)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            if (runAttemptCount < 3) Result.retry() else Result.failure() // the next period tries again anyway
        } catch (e: Exception) {
            Result.failure()
        }
    }

    /** One notification per new version. */
    private suspend fun notifyUpdate(app: ChapterlyApp) {
        val info = app.updater.latest() ?: return
        if (app.prefs.getInt(KEY_NOTIFIED, 0) >= info.code) return
        Notifications.update(app, info)
        app.prefs.edit { putInt(KEY_NOTIFIED, info.code) }
    }

    companion object {
        private const val NAME = "sync"
        private const val KEY_NOTIFIED = "update_notified"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<BackgroundSync>(4, TimeUnit.HOURS)
                .setInitialDelay(4, TimeUnit.HOURS) // the app has just synced
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            // KEEP: opening the app must not push the next run back.
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context) { WorkManager.getInstance(context).cancelUniqueWork(NAME) }
    }
}
