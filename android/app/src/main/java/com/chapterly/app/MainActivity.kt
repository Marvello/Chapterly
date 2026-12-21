package com.chapterly.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import com.chapterly.app.data.SqliteStore
import com.chapterly.app.ui.App
import com.chapterly.app.ui.ChapterlyTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("chapterly", MODE_PRIVATE)
        val store = SqliteStore(this)
        setContent {
            ChapterlyTheme {
                Surface { App(prefs, store) }
            }
        }
    }
}
