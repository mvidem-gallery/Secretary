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
}

@Dao
interface AppRuleDao {
    @Query("SELECT * FROM app_rules")
    suspend fun getAll(): List<AppRule>

    @Upsert
    suspend fun upsert(rule: AppRule)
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
}

suspend fun AppStatsDao.recordPosted(packageName: String, label: String, now: Long) {
    insertIfAbsent(AppStats(packageName = packageName, appLabel = label, windowStart = now))
    bumpShown(packageName, label, now)
}
