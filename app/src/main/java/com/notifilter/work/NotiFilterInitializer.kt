package com.notifilter.work

import android.content.Context
import androidx.work.WorkManager
import com.notifilter.data.remote.ServerSettingsSource
import com.notifilter.data.repo.SettingsSource
import com.notifilter.dataset.MilestoneChecker
import com.notifilter.notify.NotificationChannels
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Everything that must run at process start. Frontend's `NotiFilterApp` injects it and calls [start] in `onCreate`:
 * creates the four channels (spec 8.7), schedules the daily cleanup, keeps the daily summary scheduled in line with
 * the settings, and watches the dataset for the 1000 milestone. Calling it twice does nothing.
 */
@Singleton
class NotiFilterInitializer @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val scheduler: BackgroundScheduler,
    private val settings: SettingsSource,
    private val milestone: MilestoneChecker,
    private val serverSettings: ServerSettingsSource,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var started = false

    @Synchronized
    fun start() {
        if (started) return
        started = true
        NotificationChannels.createAll(context)
        scope.launch {
            runCatching { scheduler.scheduleCleanup() }
            settings.observe()
                .map { it.dailySummaryEnabled to it.dailySummaryMinute }
                .distinctUntilChanged()
                .collect { (enabled, minute) -> runCatching { scheduler.applySummary(enabled, minute) } }
        }
        scope.launch { runCatching { milestone.watch() } }
        // The server workers are scheduled only while "Використовувати модель" is on and there is a server to call
        // (the debug fake model switches the first on without the second).
        scope.launch {
            serverSettings.observe()
                .map { (it.serverEnabled && it.configured) to it.sendLabels }
                .distinctUntilChanged()
                .collect { (enabled, send) -> runCatching { scheduler.applyServer(enabled, send) } }
        }
    }
}

class AndroidWorkManagerHolder @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : WorkManagerHolder {
    override fun get(): WorkManager = WorkManager.getInstance(context)
}
