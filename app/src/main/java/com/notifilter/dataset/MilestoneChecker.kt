package com.notifilter.dataset

import com.notifilter.data.DatasetDao
import com.notifilter.data.repo.AppSettingsRepository
import com.notifilter.data.repo.SettingsSource
import com.notifilter.notify.DatasetNotifier
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Posts the "1000 collected" notification once (spec 7.3). The `milestone1000Notified` flag is set only after the notification
 * was really shown, so a denied notification permission does not use up the single chance.
 */
@Singleton
class MilestoneChecker @Inject constructor(
    private val dao: DatasetDao,
    private val settings: SettingsSource,
    private val notifier: DatasetNotifier,
) {
    private val lock = Mutex()

    /** Returns true when this call posted the notification. */
    suspend fun onUniqueCount(count: Int): Boolean = lock.withLock {
        if (count < AppSettingsRepository.DATASET_TARGET) return false
        if (settings.isMilestoneNotified()) return false
        if (!notifier.showMilestone()) return false
        settings.setMilestoneNotified(true)
        true
    }

    /** Collects the unique-record count for the life of the caller's scope. */
    suspend fun watch() {
        val counts: Flow<Int> = dao.observeUniqueCount().distinctUntilChanged()
        counts.collect { onUniqueCount(it) }
    }
}
