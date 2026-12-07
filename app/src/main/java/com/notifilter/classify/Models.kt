package com.notifilter.classify

import com.notifilter.anonymize.AnonymizedText

enum class Action { KEEP, REMOVE, SNOOZE }

enum class DecisionSource { RULE, MODEL, FALLBACK }

/**
 * Result of classifying one notification.
 * [snoozeMs] is set only for SNOOZE decisions that carry their own duration (quiet hours).
 */
data class Decision(
    val action: Action,
    val pImportant: Float?,
    val reason: String,
    val source: DecisionSource,
    val confident: Boolean,
    val snoozeMs: Long? = null,
    /**
     * Set when the model or a fallback replaced an unsure rule decision: the dataset keeps what the rules said
     * (`rule_decision`), and a model answer never becomes a weak label.
     */
    val ruleAction: Action? = null,
    val ruleReason: String? = null,
)

/** Everything the pipeline extracts from one StatusBarNotification (spec section 4, step 2). */
data class NotificationInput(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val category: String?,
    val channelId: String?,
    val postedAt: Long,
    val isFromContact: Boolean,
    val isOngoing: Boolean = false,
    val isForegroundService: Boolean = false,
    val isGroupSummary: Boolean = false,
)

interface Classifier {
    suspend fun classify(input: NotificationInput, anon: AnonymizedText): Decision
}
