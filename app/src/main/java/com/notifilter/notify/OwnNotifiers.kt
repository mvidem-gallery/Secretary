package com.notifilter.notify

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.notifilter.R
import com.notifilter.work.LabelingReminderWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** The "1000 collected" notification (spec 7.3) and its +24 h reminder. Both return false when nothing could be shown. */
interface DatasetNotifier {
    fun showMilestone(): Boolean
    fun showLabelingReminder(): Boolean
}

/** The daily summary (spec 9), channel `summary`. */
fun interface SummaryNotifier {
    fun show(removed: Int, snoozed: Int): Boolean
}

const val LABELING_DEEP_LINK = "notifilter://labeling"

class AndroidDatasetNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : DatasetNotifier {

    override fun showMilestone(): Boolean = post(
        id = ID_MILESTONE,
        text = "Зібрано 1000 сповіщень. Допоможіть навчити фільтр: розмітка займе близько 45 хвилин, її можна робити частинами.",
        withRemindAction = true,
    )

    override fun showLabelingReminder(): Boolean = post(
        id = ID_MILESTONE,
        text = "Нагадування: розмітка 1000 сповіщень займе близько 45 хвилин і допоможе навчити фільтр.",
        withRemindAction = true,
    )

    private fun post(id: Int, text: String, withRemindAction: Boolean): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        NotificationChannels.createAll(context)
        val open = PendingIntent.getActivity(context, 0, labelingIntent(context), FLAGS)
        val builder = NotificationCompat.Builder(context, NotificationChannels.DATASET)
            .setSmallIcon(R.drawable.ic_stat_notifilter)
            .setContentTitle("NotiFilter")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(0, "Почати розмітку", open)
        if (withRemindAction) {
            val remind = Intent(context, LabelingActionReceiver::class.java).setAction(ACTION_REMIND_TOMORROW)
            builder.addAction(0, "Нагадати завтра", PendingIntent.getBroadcast(context, 1, remind, FLAGS))
        }
        return try {
            manager.notify(TAG, id, builder.build())
            true
        } catch (e: SecurityException) {
            false
        }
    }

    companion object {
        const val ACTION_REMIND_TOMORROW = "com.notifilter.action.REMIND_TOMORROW"
        const val TAG = "dataset"
        const val ID_MILESTONE = 350
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

        /** Deep link `notifilter://labeling`; Frontend's MainActivity has the intent filter for it. */
        fun labelingIntent(context: Context): Intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(LABELING_DEEP_LINK)).setPackage(context.packageName)
    }
}

/**
 * Handles "Нагадати завтра": closes the notification and queues [LabelingReminderWorker] for +24 h.
 * Frontend registers it in the manifest as a non-exported receiver (see requests/0002-step6.md).
 */
class LabelingActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AndroidDatasetNotifier.ACTION_REMIND_TOMORROW) return
        LabelingReminderWorker.schedule(context)
        NotificationManagerCompat.from(context).cancel(AndroidDatasetNotifier.TAG, AndroidDatasetNotifier.ID_MILESTONE)
    }
}

class AndroidSummaryNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : SummaryNotifier {
    override fun show(removed: Int, snoozed: Int): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        NotificationChannels.createAll(context)
        val text = "Сьогодні прибрано $removed, відкладено $snoozed."
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val builder = NotificationCompat.Builder(context, NotificationChannels.SUMMARY)
            .setSmallIcon(R.drawable.ic_stat_notifilter)
            .setContentTitle("Підсумок дня")
            .setContentText(text)
            .setAutoCancel(true)
        if (open != null) builder.setContentIntent(open)
        return try {
            manager.notify("summary", 1, builder.build())
            true
        } catch (e: SecurityException) {
            false
        }
    }
}
