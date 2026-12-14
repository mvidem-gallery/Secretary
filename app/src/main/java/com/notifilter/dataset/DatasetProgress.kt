package com.notifilter.dataset

import com.notifilter.data.DatasetDao
import com.notifilter.data.repo.AppSettingsRepository
import com.notifilter.data.repo.SettingsSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

/** Spec 7.3: `uniqueCount`, `manuallyLabeled`, `target = 1000`; the labeling target grows by the next-batch size. */
data class DatasetProgress(
    val uniqueCount: Int,
    val manuallyLabeled: Int,
    val target: Int = AppSettingsRepository.DATASET_TARGET,
    /** Manual-label count at which the labeling flow is "done" (1000 first, then +150 per further batch). */
    val labelingTarget: Int = target,
    val nextBatchSize: Int = AppSettingsRepository.DEFAULT_NEXT_BATCH,
) {
    val milestoneReached: Boolean get() = uniqueCount >= target
}

class DatasetProgressTracker @Inject constructor(
    private val dao: DatasetDao,
    private val settings: SettingsSource,
) {
    fun observe(): Flow<DatasetProgress> =
        combine(dao.observeUniqueCount(), dao.observeManualCount(), settings.observe()) { unique, manual, s ->
            DatasetProgress(
                uniqueCount = unique,
                manuallyLabeled = manual,
                labelingTarget = s.labelingTarget,
                nextBatchSize = s.nextBatchSize,
            )
        }
}
