package com.chapterly.app

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews
import com.chapterly.app.reader.displayTitle
import com.chapterly.app.reader.localLibrary
import com.chapterly.app.reader.position
import com.chapterly.app.reader.readingList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Home-screen widget: the Reading tab's top novel; a tap continues it. Redrawn by [refresh], never on a timer. */
class ContinueWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch { try { refresh(context) } finally { pending.finish() } }
    }

    companion object {
        suspend fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val widget = ComponentName(context, ContinueWidget::class.java)
            if (manager.getAppWidgetIds(widget).isEmpty()) return
            manager.updateAppWidget(widget, build(context))
        }

        suspend fun build(context: Context): RemoteViews {
            val lists = readingList(localLibrary(context.app.store))
            val n = lists.unread.firstOrNull() ?: lists.caughtUp.firstOrNull()
            val views = RemoteViews(context.packageName, R.layout.widget_continue)
            views.setTextViewText(R.id.widget_title, n?.let(::displayTitle) ?: "Nothing in progress")
            views.setTextViewText(R.id.widget_status, when {
                n == null -> "Tap to pick a novel"
                (n.unread ?: 0) > 0 -> "Chapter ${position(n)} of ${n.chaptersFetched} · ${n.unread} unread"
                else -> "Chapter ${position(n)} of ${n.chaptersFetched}"
            })
            views.setOnClickPendingIntent(R.id.widget_root, OpenTarget.pending(context, 10, n?.let { OpenTarget(it.id, read = true) }))
            return views
        }
    }
}
