package com.notifilter.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.notifilter.R
import com.notifilter.data.JournalEntry
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Re-publishes a removed notification as our own (spec 8.3). */
fun interface RestoredNotifier {
    /** Returns false when the notification could not be shown (e.g. no notification permission). */
    fun show(entry: JournalEntry): Boolean
}

/**
 * Posts the original title and text in the `restored` channel. The original contentIntent is not kept (it is not
 * storable), so tapping opens the app through its launch intent, which is the fallback the spec names.
 */
class AndroidRestoredNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : RestoredNotifier {
    override fun show(entry: JournalEntry): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        ensureChannel()
        val launch = context.packageManager.getLaunchIntentForPackage(entry.packageName)
        val builder = NotificationCompat.Builder(context, CHANNEL_RESTORED)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(entry.title)
            .setContentText(entry.text)
            .setSubText(entry.appLabel)
            .setStyle(NotificationCompat.BigTextStyle().bigText(entry.text))
            .setAutoCancel(true)
        if (launch != null) {
            builder.setContentIntent(
                PendingIntent.getActivity(context, entry.id.toInt(), launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        }
        return try {
            manager.notify(NOTIFICATION_TAG, entry.id.toInt(), builder.build())
            true
        } catch (e: SecurityException) {
            false
        }
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(CHANNEL_RESTORED, "Повернуті сповіщення", NotificationManager.IMPORTANCE_DEFAULT)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_RESTORED = "restored"
        private const val NOTIFICATION_TAG = "restored"
    }
}
