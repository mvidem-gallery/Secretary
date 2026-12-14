package com.notifilter.dataset

import com.notifilter.data.DatasetDao
import com.notifilter.data.repo.AppSettingsRepository.Companion.DATASET_TARGET
import com.notifilter.ui.state.DatasetProgressSource
import com.notifilter.ui.state.DatasetProgressUi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

/**
 * Real [DatasetProgressSource]: unique records (duplicates are not counted) out of the 1000 target.
 * `labeled` is true once at least that many records carry a manual label.
 * Not bound yet: UiBindingsModule still binds the stub (see .agents/backend/requests/0001-ui-bindings.md).
 */
class RoomDatasetProgressSource @Inject constructor(private val dao: DatasetDao) : DatasetProgressSource {
    override fun observe(): Flow<DatasetProgressUi> =
        combine(dao.observeUniqueCount(), dao.observeManualCount()) { unique, manual ->
            DatasetProgressUi(uniqueCount = unique, target = DATASET_TARGET, labeled = manual >= DATASET_TARGET)
        }
}
