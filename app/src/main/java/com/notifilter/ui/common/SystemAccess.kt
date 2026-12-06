package com.notifilter.ui.common

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

data class SystemAccessState(
    val listenerAccess: Boolean = false,
    val postNotifications: Boolean = false,
    val contacts: Boolean = false,
    val batteryUnrestricted: Boolean = false,
)

fun readSystemAccess(context: Context): SystemAccessState {
    val pm = context.getSystemService(PowerManager::class.java)
    return SystemAccessState(
        listenerAccess = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName),
        postNotifications = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            has(context, Manifest.permission.POST_NOTIFICATIONS),
        contacts = has(context, Manifest.permission.READ_CONTACTS),
        batteryUnrestricted = pm?.isIgnoringBatteryOptimizations(context.packageName) == true,
    )
}

private fun has(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

/** Current access state, re-read every time the screen resumes (the user comes back from system settings). */
@Composable
fun rememberSystemAccess(): State<SystemAccessState> {
    val context = LocalContext.current
    val state = remember { mutableStateOf(readSystemAccess(context)) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) state.value = readSystemAccess(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return state
}

fun listenerSettingsIntent() = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

fun batteryExemptionIntent(context: Context) =
    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))

fun Context.startSafely(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: android.content.ActivityNotFoundException) {
        // Some OEM builds lack the screen; the status row simply stays "not granted".
    }
}
