package com.notifilter.data.repo

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import com.notifilter.pipeline.PipelineOutcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** What the pipeline did today (since local midnight). Kept notifications are not journaled, hence this counter. */
data class DayCounts(val kept: Int = 0, val removed: Int = 0, val snoozed: Int = 0) {
    val total: Int get() = kept + removed + snoozed
}

/** Daily counters for Home ("Лишено" = removed + snoozed). SKIPPED outcomes are never counted. */
interface DailyCounters {
    suspend fun increment(outcome: PipelineOutcome)

    /**
     * Counts for the current local day. A stored day that is not today reads as zeros. The flow emits on every
     * change; it does not tick at midnight, so re-collect it when the screen resumes.
     */
    fun observeToday(): Flow<DayCounts>
}

/** DataStore-backed [DailyCounters]: one day marker and three counters, reset on the first write of a new day. */
@Singleton
class DataStoreDailyCounters @Inject constructor(
    private val store: DataStore<Preferences>,
    private val clock: Clock,
) : DailyCounters {

    private fun today(): Long = LocalDate.now(clock).toEpochDay()

    override suspend fun increment(outcome: PipelineOutcome) {
        val key = when (outcome) {
            PipelineOutcome.KEPT -> KEPT
            PipelineOutcome.REMOVED -> REMOVED
            PipelineOutcome.SNOOZED -> SNOOZED
            PipelineOutcome.SKIPPED -> return
        }
        val day = today()
        store.edit { p ->
            if (p[DAY] != day) {
                p[DAY] = day
                p[KEPT] = 0
                p[REMOVED] = 0
                p[SNOOZED] = 0
            }
            p[key] = (p[key] ?: 0) + 1
        }
    }

    override fun observeToday(): Flow<DayCounts> = store.data.map { p ->
        if (p[DAY] != today()) {
            DayCounts()
        } else {
            DayCounts(p[KEPT] ?: 0, p[REMOVED] ?: 0, p[SNOOZED] ?: 0)
        }
    }

    private companion object {
        val DAY = longPreferencesKey("counter_day")
        val KEPT = intPreferencesKey("counter_kept")
        val REMOVED = intPreferencesKey("counter_removed")
        val SNOOZED = intPreferencesKey("counter_snoozed")
    }
}
