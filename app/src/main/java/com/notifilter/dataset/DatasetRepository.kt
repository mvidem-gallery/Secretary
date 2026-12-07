package com.notifilter.dataset

import com.notifilter.anonymize.AnonymizedText
import com.notifilter.anonymize.LayeredAnonymizer
import com.notifilter.anonymize.SensitiveApps
import com.notifilter.classify.Action
import com.notifilter.classify.Decision
import com.notifilter.classify.DecisionSource
import com.notifilter.classify.NotificationInput
import com.notifilter.data.DatasetDao
import com.notifilter.data.DatasetRecord
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject

/** Weak-label sources stored in [DatasetRecord.weakLabelSource] (spec 7.2). */
object WeakLabelSource {
    const val RULE = "rule"
    const val CLICK = "behavior_click"
    const val SWIPE = "behavior_swipe"
}

/** Stores anonymized notifications with dedup (spec 7.1) and applies weak labels (spec 7.2). */
class DatasetRepository @Inject constructor(
    private val dao: DatasetDao,
    private val sensitiveApps: SensitiveApps,
) {
    /**
     * Adds the notification, or counts it as a duplicate when the same anonymized text already exists.
     * Returns the id of the (new or existing) record.
     * [alwaysApps] are packages in "Always" mode: sensitive by default (spec section 6).
     */
    suspend fun record(
        input: NotificationInput,
        anon: AnonymizedText,
        decision: Decision,
        alwaysApps: Set<String>,
    ): String {
        val hash = dedupHash(input.packageName, anon.title, anon.text)
        val (label, source) = ruleLabel(decision)
        val record = DatasetRecord(
            id = UUID.randomUUID().toString(),
            dedupHash = hash,
            packageName = input.packageName,
            appLabel = input.appLabel,
            category = input.category?.lowercase(),
            channelId = LayeredAnonymizer.safeChannel(input.channelId),
            anonTitle = anon.title,
            anonText = anon.text,
            postedAt = input.postedAt,
            ruleDecision = (decision.ruleAction ?: decision.action).name,
            ruleReason = decision.ruleReason ?: decision.reason,
            weakLabel = label,
            weakLabelSource = source,
            sensitive = sensitiveApps.isSensitive(input.packageName, alwaysApps),
            unsafe = anon.unsafe,
            notificationKey = input.key,
        )
        if (dao.insertIgnore(record) != -1L) return record.id
        dao.bumpDuplicate(hash, input.key, input.postedAt)
        return dao.getByHash(hash)?.id ?: record.id
    }

    /** Confident rules label KEEP as important and REMOVE as noise. Snooze and unsure decisions give no label. */
    private fun ruleLabel(decision: Decision): Pair<Int?, String?> = when {
        // A model answer or a fallback is not a rule: it must never become a weak label.
        decision.source != DecisionSource.RULE || !decision.confident -> null to null
        decision.action == Action.KEEP -> 1 to WeakLabelSource.RULE
        decision.action == Action.REMOVE -> 0 to WeakLabelSource.RULE
        else -> null to null
    }

    /** A user label from the journal or the labeling flow. Returns false when the record does not exist. */
    suspend fun setManualLabel(id: String, important: Boolean, now: Long): Boolean =
        dao.setManualLabel(id, if (important) 1 else 0, now) > 0

    companion object {
        /** sha256 of package, title and text; a separator keeps ("ab","c") apart from ("a","bc"). */
        fun dedupHash(packageName: String, anonTitle: String, anonText: String): String {
            val bytes = "$packageName\u0000$anonTitle\u0000$anonText".toByteArray(Charsets.UTF_8)
            return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        }
    }
}
