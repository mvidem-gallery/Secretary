package com.notifilter.dataset

import com.notifilter.data.AppStatsDao
import com.notifilter.data.DatasetDao
import com.notifilter.data.StatEvent
import com.notifilter.data.recordEvent
import kotlinx.coroutines.CancellationException
import java.time.Clock
import javax.inject.Inject

/** Values of NotificationListenerService.REASON_*; copied so the logic stays plain JVM. */
object RemovalReason {
    const val CLICK = 1
    const val CANCEL = 2
    const val CANCEL_ALL = 3
    const val LISTENER_CANCEL = 10
    const val LISTENER_CANCEL_ALL = 11
    const val TIMEOUT = 19
}

/**
 * Handles onNotificationRemoved (spec 4, 5.3, 7.2): stores the removal reason and shown time, sets the behaviour
 * weak label and updates app_stats. Our own removals (listener cancel) and timeouts only get the reason stored.
 */
class RemovalHandler @Inject constructor(
    private val dao: DatasetDao,
    private val statsDao: AppStatsDao,
    private val clock: Clock,
) {
    suspend fun onRemoved(key: String, reason: Int) {
        try {
            handle(key, reason)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Behaviour data is best effort; it must never affect a notification.
        }
    }

    private suspend fun handle(key: String, reason: Int) {
        val record = dao.getByKey(key) ?: return
        val now = clock.millis()
        val shownSeconds = ((now - record.lastPostedAt) / 1000).coerceAtLeast(0)
        val (label, source) = when {
            reason == RemovalReason.CLICK -> 1 to WeakLabelSource.CLICK
            reason == RemovalReason.CANCEL && shownSeconds < SWIPE_MAX_SECONDS -> 0 to WeakLabelSource.SWIPE
            else -> null to null
        }
        dao.applyRemoval(record.id, reason, shownSeconds, label, source)
        val event = when (reason) {
            RemovalReason.CLICK -> StatEvent.CLICKED
            RemovalReason.CANCEL -> StatEvent.SWIPED // a single dismissal; "clear all" says nothing about this one
            else -> null
        }
        if (event != null) statsDao.recordEvent(record.packageName, record.appLabel, now, event)
    }

    private companion object {
        const val SWIPE_MAX_SECONDS = 10
    }
}
