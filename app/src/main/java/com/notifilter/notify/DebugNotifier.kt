package com.notifilter.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.notifilter.R
import com.notifilter.dataset.debug.DebugIdentity
import com.notifilter.dataset.debug.DebugNotificationPoster
import com.notifilter.dataset.debug.DebugNotificationSpec
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Test notifications of the debug screen. The `debug` channel is created only when a test is run, so release builds never list it. */
class AndroidDebugNotificationPoster @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : DebugNotificationPoster {

    override fun post(spec: DebugNotificationSpec, notificationId: Int): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(DebugIdentity.CHANNEL_ID, "Тестові сповіщення", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val extras = Bundle().apply {
            putString(DebugIdentity.EXTRA_FAKE_PACKAGE, spec.packageName)
            putString(DebugIdentity.EXTRA_FAKE_LABEL, spec.appLabel)
        }
        val builder = NotificationCompat.Builder(context, DebugIdentity.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_notifilter)
            .setContentTitle(spec.title)
            .setContentText(spec.text)
            .setAutoCancel(true)
            .addExtras(extras)
        spec.category?.let { builder.setCategory(it) }
        return try {
            manager.notify(TAG, notificationId, builder.build())
            true
        } catch (e: SecurityException) {
            false
        }
    }

    private companion object {
        const val TAG = "debug"
    }
}
