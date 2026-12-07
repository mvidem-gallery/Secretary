package com.notifilter.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One notification that passed the pre-filter, anonymized (spec 7.1). Fields map onto the DatasetRow of the contract:
 * see [com.notifilter.dataset.LabelResolver] for label, label_source and weight.
 */
@Entity(tableName = "dataset", indices = [Index("dedupHash", unique = true), Index("notificationKey")])
data class DatasetRecord(
    @PrimaryKey val id: String,
    /** sha256 over package, anonymized title and anonymized text. */
    val dedupHash: String,
    val packageName: String,
    val appLabel: String,
    val category: String?,
    val channelId: String?,
    val anonTitle: String,
    val anonText: String,
    val postedAt: Long,
    /** KEEP / REMOVE / SNOOZE. */
    val ruleDecision: String,
    val ruleReason: String,
    val removalReason: Int? = null,
    val shownSeconds: Long? = null,
    /** 1 / 0 / null. */
    val weakLabel: Int? = null,
    /** "rule", "behavior_click" or "behavior_swipe". */
    val weakLabelSource: String? = null,
    val manualLabel: Int? = null,
    val labeledAt: Long? = null,
    val sensitive: Boolean,
    val unsafe: Boolean,
    val duplicates: Int = 1,
    val synced: Boolean = false,
    /** Key of the latest live notification with this text; cleared once it is removed. Local only, never exported. */
    val notificationKey: String? = null,
    /** When that latest notification was posted (postedAt stays the first sighting). */
    val lastPostedAt: Long = postedAt,
)
