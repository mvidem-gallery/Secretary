package com.notifilter.service

import android.app.Notification
import android.content.ComponentName
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.notifilter.classify.NotificationInput
import com.notifilter.dataset.RemovalHandler
import com.notifilter.pipeline.FilterPipeline
import com.notifilter.pipeline.NotificationActuator
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Thin: extracts the notification and hands it to [FilterPipeline] (spec section 3). */
@AndroidEntryPoint
class NotiFilterListenerService : NotificationListenerService() {

    @Inject lateinit var pipeline: FilterPipeline
    @Inject lateinit var removalHandler: RemovalHandler

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val actuator = object : NotificationActuator {
        override fun cancel(key: String) = cancelNotification(key)
        override fun snooze(key: String, durationMs: Long) = snoozeNotification(key, durationMs)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val input = try {
            extract(sbn)
        } catch (e: Exception) {
            return // cannot read it: leave the notification alone
        }
        scope.launch { pipeline.process(input, actuator) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap?, reason: Int) {
        val key = sbn.key
        scope.launch { removalHandler.onRemoved(key, reason) }
    }

    override fun onListenerDisconnected() {
        requestRebind(ComponentName(this, NotiFilterListenerService::class.java))
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun extract(sbn: StatusBarNotification): NotificationInput {
        val n = sbn.notification
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString().orEmpty()
        @Suppress("DEPRECATION")
        val hasPeople = (extras.get(Notification.EXTRA_PEOPLE_LIST) as? Collection<*>)?.isNotEmpty() == true
        return NotificationInput(
            key = sbn.key,
            packageName = sbn.packageName,
            appLabel = appLabel(sbn.packageName),
            title = title,
            text = text,
            category = n.category,
            channelId = n.channelId,
            postedAt = sbn.postTime,
            isFromContact = hasPeople,
            isOngoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0,
            isForegroundService = n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
            isGroupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
        )
    }

    private fun appLabel(packageName: String): String = try {
        val info = packageManager.getApplicationInfo(packageName, 0)
        packageManager.getApplicationLabel(info).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        packageName
    }
}
