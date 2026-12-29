package com.chapterly.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.chapterly.app.update.UpdateInfo
import com.chapterly.app.update.UpdateState
import com.chapterly.app.update.Updater

@Composable
fun UpdateDialog(updater: Updater) {
    val s = updater.state
    if (!updater.open || s == UpdateState.None) return
    val info: UpdateInfo = when (s) {
        is UpdateState.Available -> s.info
        is UpdateState.Downloading -> s.info
        is UpdateState.Ready -> s.info
        UpdateState.None -> return
    }
    AlertDialog(
        // A stray tap outside must not throw away a running download.
        onDismissRequest = { if (s !is UpdateState.Downloading) updater.dismiss() },
        title = { Text("Chapterly ${info.version} is available") },
        text = {
            Column {
                if (s is UpdateState.Available && s.error != null)
                    Text(s.error, color = LocalTokens.current.critical, modifier = Modifier.padding(bottom = 8.dp))
                if (info.changelog.isNotBlank())
                    Text(info.changelog, modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()))
                if (s is UpdateState.Downloading) {
                    Text("Downloading… ${s.percent}%", modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                    LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            when (s) {
                is UpdateState.Available -> TextButton(onClick = updater::download) { Text(if (s.error == null) "Download" else "Try again") }
                is UpdateState.Ready -> TextButton(onClick = updater::install) { Text("Install") }
                else -> TextButton(onClick = updater::cancel) { Text("Cancel download") }
            }
        },
        dismissButton = { if (s !is UpdateState.Downloading) TextButton(onClick = updater::dismiss) { Text("Not now") } },
    )
}
