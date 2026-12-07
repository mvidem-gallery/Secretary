package com.notifilter.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.notifilter.classify.Action
import com.notifilter.data.JournalDao
import com.notifilter.data.repo.SettingsSource
import com.notifilter.notify.DatasetNotifier
import com.notifilter.notify.SummaryNotifier
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject

private const val DAY_MS = 24L * 60 * 60 * 1000

/** Clears the original texts (journal rows) older than the retention setting (spec 9). Dataset rows are anonymized and stay. */
class JournalCleanup @Inject constructor(
    private val journal: JournalDao,
    private val settings: SettingsSource,
    private val clock: Clock,
) {
    /** Returns the number of deleted rows. */
    suspend fun run(): Int {
        val days = settings.current().journalRetentionDays
        return journal.deleteOlderThan(clock.millis() - days * DAY_MS)
    }
}

/** Builds and posts the day's summary. Nothing is posted on a day without removed or snoozed notifications. */
class DailySummary @Inject constructor(
    private val journal: JournalDao,
    private val notifier: SummaryNotifier,
    private val clock: Clock,
) {
    /** Returns true when a notification was posted. */
    suspend fun run(): Boolean {
        val startOfDay = ZonedDateTime.now(clock).toLocalDate().atStartOfDay(clock.zone).toInstant().toEpochMilli()
        val today = journal.getSince(startOfDay)
        val removed = today.count { it.action == Action.REMOVE }
        val snoozed = today.count { it.action == Action.SNOOZE }
        if (removed + snoozed == 0) return false
        return notifier.show(removed, snoozed)
    }
}

/** Workers are built by WorkManager's default factory, so they reach Hilt through this entry point. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WorkEntryPoint {
    fun journalCleanup(): JournalCleanup
    fun dailySummary(): DailySummary
    fun datasetNotifier(): DatasetNotifier
}

private fun Context.entryPoint() = EntryPointAccessors.fromApplication(applicationContext, WorkEntryPoint::class.java)

class JournalCleanupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = runCatching { applicationContext.entryPoint().journalCleanup().run() }
        .fold({ Result.success() }, { Result.retry() })
}

class DailySummaryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = runCatching { applicationContext.entryPoint().dailySummary().run() }
        .fold({ Result.success() }, { Result.retry() })
}

/** "Нагадати завтра": one-shot, 24 h after the tap. */
class LabelingReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        applicationContext.entryPoint().datasetNotifier().showLabelingReminder()
        return Result.success()
    }

    companion object {
        const val UNIQUE_NAME = "labeling_reminder"

        fun schedule(context: Context) {
            val request = OneTimeWorkRequestBuilder<LabelingReminderWorker>().setInitialDelay(24, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}

/** Time until the next occurrence of a local clock time. */
object SummaryTiming {
    fun initialDelay(now: ZonedDateTime, minuteOfDay: Int): Duration {
        var next = now.toLocalDate().atStartOfDay(now.zone).plusMinutes(minuteOfDay.toLong())
        if (!next.isAfter(now)) next = next.plusDays(1)
        return Duration.between(now, next)
    }
}

/** Schedules the daily workers (spec 9). Summary is scheduled only while it is enabled. */
class BackgroundScheduler @Inject constructor(
    private val workManager: WorkManagerHolder,
    private val clock: Clock,
) {
    fun scheduleCleanup() {
        val request = PeriodicWorkRequestBuilder<JournalCleanupWorker>(1, TimeUnit.DAYS).build()
        workManager.get().enqueueUniquePeriodicWork(CLEANUP, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun applySummary(enabled: Boolean, minuteOfDay: Int) {
        val wm = workManager.get()
        if (!enabled) {
            wm.cancelUniqueWork(SUMMARY)
            return
        }
        val delay = SummaryTiming.initialDelay(ZonedDateTime.now(clock), minuteOfDay)
        val request = PeriodicWorkRequestBuilder<DailySummaryWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
            .build()
        // UPDATE: a changed time restarts the 24 h cycle from the new initial delay.
        wm.enqueueUniquePeriodicWork(SUMMARY, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    companion object {
        const val CLEANUP = "journal_cleanup"
        const val SUMMARY = "daily_summary"
    }
}

/** Lazy access, so unit tests that never schedule do not need WorkManager. */
fun interface WorkManagerHolder {
    fun get(): WorkManager
}
