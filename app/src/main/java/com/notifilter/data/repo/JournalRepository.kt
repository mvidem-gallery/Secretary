package com.notifilter.data.repo

import com.notifilter.data.AppMode
import com.notifilter.data.AppRule
import com.notifilter.data.AppRuleDao
import com.notifilter.data.AppStatsDao
import com.notifilter.data.JournalDao
import com.notifilter.data.JournalEntry
import com.notifilter.data.StatEvent
import com.notifilter.data.recordEvent
import com.notifilter.dataset.DatasetRepository
import com.notifilter.notify.RestoredNotifier
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Clock
import javax.inject.Inject

data class JournalApp(val packageName: String, val appLabel: String)

enum class RestoreResult { RESTORED, NOT_SHOWN, NOT_FOUND }

/** Everything the journal screen and the "recent removed" list on Home need (spec 8.2, 8.3). */
interface JournalSource {
    /** Removed and snoozed notifications, newest first, optionally filtered by app and a text query. */
    fun observe(query: String = "", packageName: String? = null): Flow<List<JournalEntry>>
    fun observeApps(): Flow<List<JournalApp>>

    /**
     * "Повернути": posts our own notification with the original text, labels the record important (manual 1)
     * and counts the restore for the heuristic. The label and the count are saved even if the notification
     * could not be shown (result NOT_SHOWN), because the user's intent is clear.
     */
    suspend fun restore(id: Long): RestoreResult

    /** "Це було важливо": manual label 1 without re-posting. Returns false if the entry is unknown. */
    suspend fun markImportant(id: Long): Boolean

    /** "Це шум": manual label 0. Returns false if the entry is unknown. */
    suspend fun markNoise(id: Long): Boolean

    /** "Завжди лишати цей застосунок". */
    suspend fun alwaysKeep(packageName: String)
}

class JournalRepository @Inject constructor(
    private val journalDao: JournalDao,
    private val dataset: DatasetRepository,
    private val statsDao: AppStatsDao,
    private val ruleDao: AppRuleDao,
    private val notifier: RestoredNotifier,
    private val clock: Clock,
) : JournalSource {

    override fun observe(query: String, packageName: String?): Flow<List<JournalEntry>> =
        journalDao.observeAll().map { entries ->
            val q = query.trim().lowercase()
            entries.filter { e ->
                (packageName == null || e.packageName == packageName) &&
                    (q.isEmpty() || listOf(e.appLabel, e.title, e.text, e.reason).any { it.lowercase().contains(q) })
            }
        }

    override fun observeApps(): Flow<List<JournalApp>> = journalDao.observeAll().map { entries ->
        entries.distinctBy { it.packageName }
            .map { JournalApp(it.packageName, it.appLabel) }
            .sortedBy { it.appLabel.lowercase() }
    }

    override suspend fun restore(id: Long): RestoreResult {
        val entry = journalDao.getById(id) ?: return RestoreResult.NOT_FOUND
        val shown = notifier.show(entry)
        label(entry, important = true)
        statsDao.recordEvent(entry.packageName, entry.appLabel, clock.millis(), StatEvent.RESTORED)
        return if (shown) RestoreResult.RESTORED else RestoreResult.NOT_SHOWN
    }

    override suspend fun markImportant(id: Long): Boolean {
        val entry = journalDao.getById(id) ?: return false
        return label(entry, important = true)
    }

    override suspend fun markNoise(id: Long): Boolean {
        val entry = journalDao.getById(id) ?: return false
        return label(entry, important = false)
    }

    override suspend fun alwaysKeep(packageName: String) = ruleDao.upsert(AppRule(packageName, AppMode.ALWAYS))

    private suspend fun label(entry: JournalEntry, important: Boolean): Boolean {
        val datasetId = entry.datasetId ?: return false
        return dataset.setManualLabel(datasetId, important, clock.millis())
    }
}
