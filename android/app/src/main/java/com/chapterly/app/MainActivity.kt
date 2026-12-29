package com.chapterly.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chapterly.app.ui.App
import com.chapterly.app.ui.ChapterlyTheme
import com.chapterly.app.ui.UpdateDialog

class MainActivity : ComponentActivity() {
    private var target by mutableStateOf<OpenTarget?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) target = OpenTarget.from(intent) // a recreated activity gets the old intent again
        setContent {
            ChapterlyTheme {
                Surface { App(app, target) { target = null } }
                UpdateDialog(app.updater)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        target = OpenTarget.from(intent)
    }

    override fun onStart() {
        super.onStart()
        app.updater.check()
    }
}
