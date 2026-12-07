package com.notifilter.dataset

import com.notifilter.data.DatasetDao
import com.notifilter.data.DatasetRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** In-memory [DatasetDao] for tests that do not need SQL (the SQL itself is covered by the Room tests). */
class FakeDatasetDao(var failInsert: Boolean = false) : DatasetDao {
    val rows = mutableListOf<DatasetRecord>()

    override suspend fun insertIgnore(record: DatasetRecord): Long {
        if (failInsert) error("db down")
        if (rows.any { it.dedupHash == record.dedupHash }) return -1
        rows += record
        return rows.size.toLong()
    }

    override suspend fun getByHash(hash: String) = rows.firstOrNull { it.dedupHash == hash }
    override suspend fun getById(id: String) = rows.firstOrNull { it.id == id }
    override suspend fun getByKey(key: String) =
        rows.filter { it.notificationKey == key }.maxByOrNull { it.lastPostedAt }

    private fun update(id: String, change: (DatasetRecord) -> DatasetRecord): Int {
        val i = rows.indexOfFirst { it.id == id }
        if (i < 0) return 0
        rows[i] = change(rows[i])
        return 1
    }

    override suspend fun bumpDuplicate(hash: String, key: String, postedAt: Long): Int {
        val id = getByHash(hash)?.id ?: return 0
        return update(id) { it.copy(duplicates = it.duplicates + 1, notificationKey = key, lastPostedAt = postedAt) }
    }

    override suspend fun applyRemoval(id: String, reason: Int, shownSeconds: Long, label: Int?, source: String?) {
        update(id) {
            val keep = it.weakLabelSource == "rule" || label == null
            it.copy(
                removalReason = reason,
                shownSeconds = shownSeconds,
                notificationKey = null,
                weakLabel = if (keep) it.weakLabel else label,
                weakLabelSource = if (keep) it.weakLabelSource else source,
            )
        }
    }

    override suspend fun setManualLabel(id: String, label: Int, now: Long) =
        update(id) { it.copy(manualLabel = label, labeledAt = now, synced = false) }

    override suspend fun getUnsynced(limit: Int): List<DatasetRecord> =
        rows.filter { !it.synced && !it.sensitive && !it.unsafe && (it.manualLabel != null || it.weakLabel != null) }
            .sortedWith(compareBy({ it.postedAt }, { it.id })).take(limit)

    override suspend fun markSynced(ids: List<String>): Int {
        var n = 0
        ids.forEach { n += update(it) { r -> r.copy(synced = true) } }
        return n
    }

    override suspend fun deleteById(id: String): Int = if (rows.removeAll { it.id == id }) 1 else 0
    override suspend fun deleteAll(): Int = rows.size.also { rows.clear() }

    override suspend fun deleteSynthetic(): Int {
        val n = rows.count { it.id.startsWith("debug-") }
        rows.removeAll { it.id.startsWith("debug-") }
        return n
    }
    override suspend fun count(): Int = rows.size

    override fun observeUniqueCount(): Flow<Int> = flowOf(rows.size)
    override fun observeManualCount(): Flow<Int> = flowOf(rows.count { it.manualLabel != null })
    override fun observeManualCount(label: Int): Flow<Int> = flowOf(rows.count { it.manualLabel == label })
    override fun observeUnlabeled(): Flow<List<DatasetRecord>> = flowOf(rows.filter { it.manualLabel == null })
    override suspend fun clearManualLabel(id: String) = update(id) { it.copy(manualLabel = null, labeledAt = null) }
    override suspend fun getAll(): List<DatasetRecord> = rows.sortedBy { it.postedAt }
}
