package com.notifilter.data.repo

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** Settings of spec 8.6 that are not filtering rules, plus the labeling and milestone state (7.3). */
data class AppSettings(
    /** "Прибрати беззвучно" (only meaningful when the remove action is not "snooze"). */
    val removeSilently: Boolean = false,
    val dailySummaryEnabled: Boolean = false,
    /** Minutes after local midnight. */
    val dailySummaryMinute: Int = AppSettingsRepository.DEFAULT_SUMMARY_MINUTE,
    /** 1, 7 or 30 days. */
    val journalRetentionDays: Int = AppSettingsRepository.DEFAULT_RETENTION_DAYS,
    /** How many more records one further labeling batch adds to the labeling target (default +150). */
    val nextBatchSize: Int = AppSettingsRepository.DEFAULT_NEXT_BATCH,
    /** Labeled-by-hand count at which the labeling flow shows "Готово". Starts at 1000 and is never lower. */
    val labelingTarget: Int = AppSettingsRepository.DATASET_TARGET,
)

/** Reads and writes [AppSettings] and the `milestone1000Notified` flag. The remove action itself is in [RulesSource]. */
interface SettingsSource {
    fun observe(): Flow<AppSettings>
    suspend fun current(): AppSettings

    suspend fun setRemoveSilently(value: Boolean)
    suspend fun setDailySummary(enabled: Boolean, minuteOfDay: Int)

    /** Only 1, 7 or 30 are accepted; any other value becomes the nearest allowed one. */
    suspend fun setJournalRetentionDays(days: Int)
    suspend fun setNextBatchSize(size: Int)

    /** Raises the labeling target to (labeled so far or the old target, whichever is higher) + [AppSettings.nextBatchSize]. */
    suspend fun startNextBatch(labeledSoFar: Int)

    /** Back to the first target (1000) and the milestone notification unused again: "Очистити датасет". */
    suspend fun resetLabelingProgress()

    suspend fun isMilestoneNotified(): Boolean
    suspend fun setMilestoneNotified(value: Boolean)
}

@Singleton
class AppSettingsRepository @Inject constructor(private val store: DataStore<Preferences>) : SettingsSource {

    override fun observe(): Flow<AppSettings> = store.data.map { p ->
        AppSettings(
            removeSilently = p[REMOVE_SILENT] ?: false,
            dailySummaryEnabled = p[SUMMARY_ON] ?: false,
            dailySummaryMinute = p[SUMMARY_MINUTE] ?: DEFAULT_SUMMARY_MINUTE,
            journalRetentionDays = p[RETENTION_DAYS] ?: DEFAULT_RETENTION_DAYS,
            nextBatchSize = p[NEXT_BATCH] ?: DEFAULT_NEXT_BATCH,
            labelingTarget = labelingTarget(p),
        )
    }

    override suspend fun current(): AppSettings = observe().first()

    override suspend fun setRemoveSilently(value: Boolean) {
        store.edit { it[REMOVE_SILENT] = value }
    }

    override suspend fun setDailySummary(enabled: Boolean, minuteOfDay: Int) {
        store.edit {
            it[SUMMARY_ON] = enabled
            it[SUMMARY_MINUTE] = minuteOfDay.coerceIn(0, MINUTES_PER_DAY - 1)
        }
    }

    override suspend fun setJournalRetentionDays(days: Int) {
        store.edit { it[RETENTION_DAYS] = RETENTION_CHOICES.minBy { c -> kotlin.math.abs(c - days) } }
    }

    override suspend fun setNextBatchSize(size: Int) {
        store.edit { it[NEXT_BATCH] = size.coerceIn(1, MAX_BATCH) }
    }

    override suspend fun startNextBatch(labeledSoFar: Int) {
        store.edit {
            val size = it[NEXT_BATCH] ?: DEFAULT_NEXT_BATCH
            val old = labelingTarget(it)
            it[LABELING_TARGET] = maxOf(old, labeledSoFar) + size
        }
    }

    override suspend fun resetLabelingProgress() {
        store.edit {
            it.remove(LABELING_TARGET)
            it[MILESTONE] = false
        }
    }

    override suspend fun isMilestoneNotified(): Boolean = store.data.first()[MILESTONE] ?: false

    override suspend fun setMilestoneNotified(value: Boolean) {
        store.edit { it[MILESTONE] = value }
    }

    /** A target stored by an earlier version (350, 500...) is raised to [DATASET_TARGET]. */
    private fun labelingTarget(p: Preferences) = maxOf(p[LABELING_TARGET] ?: DATASET_TARGET, DATASET_TARGET)

    companion object {
        const val DATASET_TARGET = 1000
        const val DEFAULT_NEXT_BATCH = 150
        const val MAX_BATCH = 1000
        const val DEFAULT_RETENTION_DAYS = 7
        const val DEFAULT_SUMMARY_MINUTE = 21 * 60
        val RETENTION_CHOICES = listOf(1, 7, 30)
        private const val MINUTES_PER_DAY = 24 * 60

        private val REMOVE_SILENT = booleanPreferencesKey("remove_silently")
        private val SUMMARY_ON = booleanPreferencesKey("summary_enabled")
        private val SUMMARY_MINUTE = intPreferencesKey("summary_minute")
        private val RETENTION_DAYS = intPreferencesKey("journal_retention_days")
        private val NEXT_BATCH = intPreferencesKey("next_batch_size")
        private val LABELING_TARGET = intPreferencesKey("labeling_target")
        // `milestone350Notified` of earlier versions stays in the store, unused.
        private val MILESTONE = booleanPreferencesKey("milestone1000Notified")
    }
}
