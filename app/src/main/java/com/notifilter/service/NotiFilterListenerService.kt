package com.notifilter.service

import android.app.Notification
import android.content.ComponentName
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.notifilter.BuildConfig
import com.notifilter.classify.NotificationInput
import com.notifilter.dataset.debug.DebugIdentity
import com.notifilter.pipeline.OwnPackage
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
    @Inject @OwnPackage lateinit var ownPackage: String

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
        // Debug builds only: the debug screen's test notifications carry a fake app identity, so the pipeline does
        // not skip them as our own. Anything else (and every release build) gets the real package.
        val fake = DebugIdentity.resolve(
            ownPackage, sbn.packageName, n.channelId,
            extras.getString(DebugIdentity.EXTRA_FAKE_PACKAGE), extras.getString(DebugIdentity.EXTRA_FAKE_LABEL),
            BuildConfig.DEBUG,
        )
        return NotificationInput(
            key = sbn.key,
            packageName = fake?.packageName ?: sbn.packageName,
            appLabel = fake?.appLabel ?: appLabel(sbn.packageName),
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
