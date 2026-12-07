package com.notifilter.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.notifilter.classify.Action
import com.notifilter.classify.DecisionSource

/** A removed or snoozed notification. Holds the ORIGINAL text so it can be restored (local only, time-limited). */
@Entity(tableName = "journal", indices = [Index("postedAt"), Index("packageName")])
data class JournalEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val notificationKey: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val category: String?,
    val channelId: String?,
    val postedAt: Long,
    val action: Action,
    val reason: String,
    val source: DecisionSource,
    val pImportant: Float?,
    val createdAt: Long,
    /** [DatasetRecord.id] of the same notification, so journal actions can label it. Null for rows from before v2. */
    val datasetId: String? = null,
)

enum class AppMode { ALWAYS, AUTO, REMOVE }

/** Per-app filtering mode chosen by the user ("Завжди / Авто / Прибирати"). */
@Entity(tableName = "app_rules")
data class AppRule(
    @PrimaryKey val packageName: String,
    val mode: AppMode,
)

/** Per-app behaviour statistics feeding the heuristic score (spec 5.3). */
@Entity(tableName = "app_stats")
data class AppStats(
    @PrimaryKey val packageName: String,
    val appLabel: String,
    val shown: Int = 0,
    val clicked: Int = 0,
    val swiped: Int = 0,
    val restored: Int = 0,
    /** Start of the current 24 h counting window (tumbling) and the notifications seen in it. */
    val windowStart: Long = 0,
    val windowCount: Int = 0,
)
