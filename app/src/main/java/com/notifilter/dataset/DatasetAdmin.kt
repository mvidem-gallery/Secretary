package com.notifilter.dataset

import com.notifilter.data.DatasetDao
import com.notifilter.data.log.AppLog
import com.notifilter.data.repo.SettingsSource
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

/** "Переглянути записи" -> delete a record, and "Очистити датасет" (spec 8.5). Bound in `di/DataModule.kt`. */
interface DatasetAdmin {
    /** Deletes one dataset row. False when it does not exist or the database failed. */
    suspend fun delete(id: String): Boolean

    /**
     * Deletes every dataset row and starts over: the `milestone1000Notified` flag, the labeling target (back to 1000)
     * and the session queue (skipped cards, undo stack) are reset. Journal and app statistics are kept.
     * False when the database failed (nothing is reset then).
     */
    suspend fun clear(): Boolean
}

class DatasetAdminRepository @Inject constructor(
    private val dao: DatasetDao,
    private val settings: SettingsSource,
    private val labeling: LabelingRepository,
) : DatasetAdmin {

    override suspend fun delete(id: String): Boolean = try {
        val removed = dao.deleteById(id) > 0
        if (removed) labeling.forget(id)
        removed
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w("Dataset delete failed", e)
        false
    }

    override suspend fun clear(): Boolean = try {
        dao.deleteAll()
        settings.resetLabelingProgress()
        labeling.resetSession()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w("Dataset clear failed", e)
        false
    }
}
