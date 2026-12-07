package com.notifilter.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface JournalDao {
    @Insert
    suspend fun insert(entry: JournalEntry): Long

    @Query("SELECT * FROM journal ORDER BY postedAt DESC")
    fun observeAll(): Flow<List<JournalEntry>>

    @Query("SELECT * FROM journal WHERE id = :id")
    suspend fun getById(id: Long): JournalEntry?

    @Query("DELETE FROM journal WHERE createdAt < :before")
    suspend fun deleteOlderThan(before: Long): Int

    @Query("SELECT * FROM journal WHERE createdAt >= :since")
    suspend fun getSince(since: Long): List<JournalEntry>
}

@Dao
interface AppRuleDao {
    @Query("SELECT * FROM app_rules")
    suspend fun getAll(): List<AppRule>

    @Query("SELECT * FROM app_rules")
    fun observeAll(): Flow<List<AppRule>>

    @Upsert
    suspend fun upsert(rule: AppRule)

    @Upsert
    suspend fun upsertAll(rules: List<AppRule>)
}

@Dao
interface AppStatsDao {
    @Query("SELECT * FROM app_stats WHERE packageName = :packageName")
    suspend fun get(packageName: String): AppStats?

    @Query("SELECT * FROM app_stats ORDER BY appLabel")
    fun observeAll(): Flow<List<AppStats>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(stats: AppStats)

    /** All SET expressions read the pre-update row, so the window reset is consistent. */
    @Query(
        """UPDATE app_stats SET appLabel = :label, shown = shown + 1,
           windowCount = CASE WHEN :now - windowStart > 86400000 THEN 1 ELSE windowCount + 1 END,
           windowStart = CASE WHEN :now - windowStart > 86400000 THEN :now ELSE windowStart END
           WHERE packageName = :packageName""",
    )
    suspend fun bumpShown(packageName: String, label: String, now: Long)

    @Query("UPDATE app_stats SET clicked = clicked + 1 WHERE packageName = :packageName")
    suspend fun bumpClicked(packageName: String)

    @Query("UPDATE app_stats SET swiped = swiped + 1 WHERE packageName = :packageName")
    suspend fun bumpSwiped(packageName: String)

    @Query("UPDATE app_stats SET restored = restored + 1 WHERE packageName = :packageName")
    suspend fun bumpRestored(packageName: String)
}

enum class StatEvent { CLICKED, SWIPED, RESTORED }

/** Counts a user event for an app, creating the row first if the best-effort "shown" write never made one. */
suspend fun AppStatsDao.recordEvent(packageName: String, label: String, now: Long, event: StatEvent) {
    insertIfAbsent(AppStats(packageName = packageName, appLabel = label, windowStart = now))
    when (event) {
        StatEvent.CLICKED -> bumpClicked(packageName)
        StatEvent.SWIPED -> bumpSwiped(packageName)
        StatEvent.RESTORED -> bumpRestored(packageName)
    }
}

@Dao
interface DatasetDao {
    /** Returns -1 when a row with the same dedupHash exists. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(record: DatasetRecord): Long

    @Query("SELECT * FROM dataset WHERE dedupHash = :hash")
    suspend fun getByHash(hash: String): DatasetRecord?

    @Query("SELECT * FROM dataset WHERE id = :id")
    suspend fun getById(id: String): DatasetRecord?

    @Query("SELECT * FROM dataset WHERE notificationKey = :key ORDER BY lastPostedAt DESC LIMIT 1")
    suspend fun getByKey(key: String): DatasetRecord?

    @Query("UPDATE dataset SET duplicates = duplicates + 1, notificationKey = :key, lastPostedAt = :postedAt WHERE dedupHash = :hash")
    suspend fun bumpDuplicate(hash: String, key: String, postedAt: Long): Int

    /**
     * Records the removal. A behaviour label never replaces a rule label (export priority: manual > rule > behavior),
     * and a null label leaves the existing one untouched.
     */
    @Query(
        """UPDATE dataset SET removalReason = :reason, shownSeconds = :shownSeconds, notificationKey = NULL,
           weakLabel = CASE WHEN weakLabelSource = 'rule' OR :label IS NULL THEN weakLabel ELSE :label END,
           weakLabelSource = CASE WHEN weakLabelSource = 'rule' OR :label IS NULL THEN weakLabelSource ELSE :source END
           WHERE id = :id""",
    )
    suspend fun applyRemoval(id: String, reason: Int, shownSeconds: Long, label: Int?, source: String?)

    /** A new manual label is the most valuable one, so the row is marked unsynced and goes to the server again. */
    @Query("UPDATE dataset SET manualLabel = :label, labeledAt = :now, synced = 0 WHERE id = :id")
    suspend fun setManualLabel(id: String, label: Int, now: Long): Int

    /**
     * The next rows for `POST /v1/labels` (spec 9, 10.2): never sensitive, never unsafe, and with some label.
     * Oldest first, so a backlog drains in order.
     */
    @Query(
        """SELECT * FROM dataset WHERE synced = 0 AND sensitive = 0 AND unsafe = 0
           AND (manualLabel IS NOT NULL OR weakLabel IS NOT NULL) ORDER BY postedAt, id LIMIT :limit""",
    )
    suspend fun getUnsynced(limit: Int): List<DatasetRecord>

    @Query("UPDATE dataset SET synced = 1 WHERE id IN (:ids)")
    suspend fun markSynced(ids: List<String>): Int

    @Query("DELETE FROM dataset WHERE id = :id")
    suspend fun deleteById(id: String): Int

    @Query("DELETE FROM dataset")
    suspend fun deleteAll(): Int

    /** Rows made by the debug tools (ids start with `debug-`), so they can be removed again. */
    @Query("DELETE FROM dataset WHERE id LIKE 'debug-%'")
    suspend fun deleteSynthetic(): Int

    @Query("SELECT COUNT(*) FROM dataset")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM dataset")
    fun observeUniqueCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM dataset WHERE manualLabel IS NOT NULL")
    fun observeManualCount(): Flow<Int>

    /** Manual labels with this value (1 = important, 0 = noise). */
    @Query("SELECT COUNT(*) FROM dataset WHERE manualLabel = :label")
    fun observeManualCount(label: Int): Flow<Int>

    /** Every record without a manual label: the labeling batch (ordered in [com.notifilter.dataset.LabelingQueue]). */
    @Query("SELECT * FROM dataset WHERE manualLabel IS NULL")
    fun observeUnlabeled(): Flow<List<DatasetRecord>>

    @Query("UPDATE dataset SET manualLabel = NULL, labeledAt = NULL WHERE id = :id")
    suspend fun clearManualLabel(id: String): Int

    @Query("SELECT * FROM dataset ORDER BY postedAt, id")
    suspend fun getAll(): List<DatasetRecord>
}

suspend fun AppStatsDao.recordPosted(packageName: String, label: String, now: Long) {
    insertIfAbsent(AppStats(packageName = packageName, appLabel = label, windowStart = now))
    bumpShown(packageName, label, now)
}
