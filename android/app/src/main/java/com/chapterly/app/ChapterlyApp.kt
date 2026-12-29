package com.chapterly.app

import android.app.Application
import android.content.Context
import com.chapterly.app.data.CookieVault
import com.chapterly.app.data.SqliteStore
import com.chapterly.app.net.PersistentCookieJar
import com.chapterly.app.update.Updater

/** One store and one cookie jar per process: the screens, the background sync and the widget share them. */
class ChapterlyApp : Application() {
    val prefs by lazy { getSharedPreferences("chapterly", MODE_PRIVATE) }
    val store by lazy { SqliteStore(this) }
    val jar by lazy { CookieVault(prefs).let { PersistentCookieJar(it::load, it::save) } }
    val updater by lazy { Updater(this) }

    companion object { const val KEY_BASE = "base_url" }
}

val Context.app get() = applicationContext as ChapterlyApp
