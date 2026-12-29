package com.chapterly.app.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

private fun exempt(context: Context) =
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

@SuppressLint("BatteryLife") // Play Store policy; Chapterly ships through Zealot
private fun askExemption(context: Context) = try {
    context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()))
} catch (_: ActivityNotFoundException) { // some ROMs drop the dialog
    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
}

/** The extra switch some makers hide outside Android's own battery setting (vitalix BatteryGuardian). */
internal fun makerHint(maker: String): String? = when (maker.lowercase()) {
    "samsung" -> "On Samsung, also add Chapterly under Settings, Battery, Background usage limits, Never sleeping apps."
    "xiaomi", "redmi", "poco" -> "On Xiaomi, also turn on Autostart for Chapterly and set its battery saver to No restrictions."
    "oppo", "realme", "oneplus" -> "On this phone, also allow auto-launch and background activity in Chapterly's app info."
    "vivo", "iqoo" -> "On Vivo, also turn on Auto-start and High background power consumption for Chapterly."
    "huawei", "honor" -> "On this phone, also set Chapterly to Manage manually, with Auto-launch and Run in background on."
    "asus" -> "On Asus, also allow Chapterly in the Auto-start Manager."
    else -> null
}

/** Account tab: shown only while Android may hold back the background sync. */
@Composable
fun BackgroundCard() {
    val context = LocalContext.current
    val t = LocalTokens.current
    var allowed by remember { mutableStateOf(exempt(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = exempt(context) } // back from the system dialog
    if (allowed) return
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text("Battery saving may delay new chapters while the app is closed.", color = t.muted, fontSize = 14.sp)
        makerHint(Build.MANUFACTURER)?.let { Text(it, color = t.muted, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp)) }
        OutlinedButton(onClick = { askExemption(context) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Allow background sync") }
    }
}
