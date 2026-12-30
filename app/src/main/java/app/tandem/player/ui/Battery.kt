package app.tandem.player.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Whether the phone lets Tandem run while it sleeps, and the way to ask for that. */
class BatteryAccess(val allowed: Boolean, val ask: () -> Unit)

@SuppressLint("BatteryLife")
@Composable
fun rememberBatteryAccess(): BatteryAccess {
    val context = LocalContext.current
    fun check() = (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName)
    var allowed by remember { mutableStateOf(check()) }
    // The answer is given on a screen of Android's, so look again on the way back.
    LifecycleResumeEffect(Unit) {
        allowed = check()
        onPauseOrDispose {}
    }
    return BatteryAccess(allowed) {
        // Some phones have no such screen. Background play still works as well as the phone allows.
        runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + context.packageName))) }
            .recoverCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }
}
