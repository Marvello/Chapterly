package com.chapterly.app.ui

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

/** Reader display settings (web lib/reader/settings.ts); each field checked on its own, bad values keep the default. */
data class ReaderSettings(
    val fontSize: Int = 18,
    val lineHeight: Float = 1.7f,
    val theme: String = "system", // system | light | sepia | dark
    val font: String = "serif", // serif | sans
    val width: String = "normal", // narrow | normal | wide
) {
    companion object {
        val FONT_SIZE = 14..28
        const val LINE_MIN = 1.3f
        const val LINE_MAX = 2.2f
        val THEMES = listOf("system", "light", "sepia", "dark")
        val FONTS = listOf("serif", "sans")
        val WIDTHS = listOf("narrow", "normal", "wide")
    }
}

/** Per-device choices (web viewPref / orderPref / settings), remembered in SharedPreferences, observable by Compose. */
class DevicePrefs(private val prefs: SharedPreferences) {
    /** Library layout: posters (phone default, as on the web) or list. */
    var libraryView by mutableStateOf(prefs.getString("library_view", "posters")!!)
        private set
    /** Chapter list order: newest first unless you picked oldest first. */
    var chapterDesc by mutableStateOf(prefs.getBoolean("chapter_desc", true))
        private set
    var reader by mutableStateOf(load())
        private set

    fun updateLibraryView(v: String) { libraryView = v; prefs.edit { putString("library_view", v) } }
    fun updateChapterDesc(v: Boolean) { chapterDesc = v; prefs.edit { putBoolean("chapter_desc", v) } }

    fun updateReader(s: ReaderSettings) {
        reader = s
        prefs.edit {
            putInt("rs_font_size", s.fontSize); putFloat("rs_line_height", s.lineHeight)
            putString("rs_theme", s.theme); putString("rs_font", s.font); putString("rs_width", s.width)
        }
    }

    private fun load(): ReaderSettings {
        val d = ReaderSettings()
        fun oneOf(key: String, options: List<String>, def: String) = prefs.getString(key, def)?.takeIf { it in options } ?: def
        return ReaderSettings(
            fontSize = prefs.getInt("rs_font_size", d.fontSize).takeIf { it in ReaderSettings.FONT_SIZE } ?: d.fontSize,
            lineHeight = prefs.getFloat("rs_line_height", d.lineHeight)
                .takeIf { it in ReaderSettings.LINE_MIN..ReaderSettings.LINE_MAX } ?: d.lineHeight,
            theme = oneOf("rs_theme", ReaderSettings.THEMES, d.theme),
            font = oneOf("rs_font", ReaderSettings.FONTS, d.font),
            width = oneOf("rs_width", ReaderSettings.WIDTHS, d.width),
        )
    }
}
