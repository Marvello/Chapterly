package com.chapterly.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.chapterly.app.reader.LibraryNovel
import com.chapterly.app.reader.displayTitle
import com.chapterly.app.update.UpdateInfo

/** What a notification or the widget opens: a novel's page, or its reader at the saved spot. */
data class OpenTarget(val novelId: Long, val read: Boolean) {
    companion object {
        private const val NOVEL = "novel"
        private const val READ = "read"

        fun from(intent: Intent?): OpenTarget? =
            intent?.getLongExtra(NOVEL, 0)?.takeIf { it > 0 }?.let { OpenTarget(it, intent.getBooleanExtra(READ, false)) }

        /** `code` tells pending intents apart: Android ignores extras when comparing them. */
        fun pending(context: Context, code: Int, target: OpenTarget?): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (target != null) intent.putExtra(NOVEL, target.novelId).putExtra(READ, target.read)
            return PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}

object Notifications {
    private const val CHAPTERS = 1
    private const val UPDATE = 2

    fun newChapters(context: Context, gained: List<Pair<LibraryNovel, Int>>) {
        if (gained.isEmpty()) return
        val count = gained.sumOf { it.second }.let { if (it == 1) "1 new chapter" else "$it new chapters" }
        val one = gained.singleOrNull()?.first
        show(context, CHAPTERS, "New chapters",
            title = one?.let(::displayTitle) ?: count,
            text = if (one != null) count else gained.joinToString(", ") { displayTitle(it.first) },
            target = one?.let { OpenTarget(it.id, read = false) })
    }

    fun update(context: Context, info: UpdateInfo) =
        show(context, UPDATE, "App updates", "Chapterly ${info.version} is available", "Open the app to install it.", null)

    /** Sign-out: the next account must not see this one's titles. */
    fun clearChapters(context: Context) = manager(context).cancel(CHAPTERS)

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    /** Dropped by the system when the user hasn't allowed notifications. */
    private fun show(context: Context, id: Int, channel: String, title: String, text: String, target: OpenTarget?) {
        manager(context).createNotificationChannel(NotificationChannel(channel, channel, NotificationManager.IMPORTANCE_DEFAULT))
        manager(context).notify(id, NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true).setContentIntent(OpenTarget.pending(context, id, target)).build())
    }
}
