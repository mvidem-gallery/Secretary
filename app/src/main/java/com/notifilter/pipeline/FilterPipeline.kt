package com.notifilter.pipeline

import com.notifilter.anonymize.Anonymizer
import com.notifilter.classify.Action
import com.notifilter.classify.Classifier
import com.notifilter.classify.NotificationInput
import com.notifilter.classify.ProtectedNotifications
import com.notifilter.classify.RuleSettingsSource
import com.notifilter.data.AppMode
import com.notifilter.data.AppStatsDao
import com.notifilter.dataset.DatasetRepository
import com.notifilter.data.JournalDao
import com.notifilter.data.JournalEntry
import com.notifilter.data.recordPosted
import com.notifilter.data.repo.DailyCounters
import kotlinx.coroutines.CancellationException
import java.time.Clock
import javax.inject.Inject
import javax.inject.Qualifier

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class OwnPackage

/** What the pipeline does to the real notification. Implemented by the listener service. */
interface NotificationActuator {
    fun cancel(key: String)
    fun snooze(key: String, durationMs: Long)
}

enum class PipelineOutcome { SKIPPED, KEPT, REMOVED, SNOOZED }

/**
 * Spec section 4: pre-filter, anonymize, classify, act, persist. Any failure means KEEP.
 *
 * Deviation from the spec order: the journal row is written BEFORE the notification is cancelled,
 * so a database failure can never leave a removed notification without a journal entry.
 * Every notification that passes the pre-filter also goes into the dataset (deduplicated). The 1000 milestone
 * notification arrives in step 6.
 */
class FilterPipeline @Inject constructor(
    private val anonymizer: Anonymizer,
    private val classifier: Classifier,
    private val settingsSource: RuleSettingsSource,
    private val journalDao: JournalDao,
    private val statsDao: AppStatsDao,
    private val datasetRepository: DatasetRepository,
    private val clock: Clock,
    private val counters: DailyCounters,
    @param:OwnPackage private val ownPackage: String,
) {
    suspend fun process(input: NotificationInput, actuator: NotificationActuator): PipelineOutcome {
        if (!passesPreFilter(input)) return PipelineOutcome.SKIPPED
        return try {
            val anon = anonymizer.anonymize(input)
            val decision = ProtectedNotifications.guard(input, classifier.classify(input, anon))
            val settings = settingsSource.load()
            // Filter off: classify and record as usual (the dataset keeps its weak labels), but never act.
            val outcome = if (!settings.filterEnabled) {
                PipelineOutcome.KEPT
            } else {
                when (decision.action) {
                    Action.KEEP -> PipelineOutcome.KEPT
                    Action.SNOOZE -> PipelineOutcome.SNOOZED
                    Action.REMOVE -> PipelineOutcome.REMOVED
                }
            }
            // Stats and the dataset row are best effort and must not block the decision.
            runCatching { statsDao.recordPosted(input.packageName, input.appLabel, clock.millis()) }
            val alwaysApps = settings.appModes.filterValues { it == AppMode.ALWAYS }.keys
            val datasetId = try {
                datasetRepository.record(input, anon, decision, alwaysApps)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (outcome == PipelineOutcome.KEPT) {
                countSafely(outcome)
                return outcome
            }

            val removeSnoozeMs = settings.removeSnoozeMinutes?.let { it * 60_000L }
            val snoozeMs = when (decision.action) {
                Action.SNOOZE -> decision.snoozeMs ?: DEFAULT_SNOOZE_MS
                else -> removeSnoozeMs
            }
            val journaled = if (snoozeMs != null) Action.SNOOZE else decision.action
            journalDao.insert(
                JournalEntry(
                    notificationKey = input.key,
                    packageName = input.packageName,
                    appLabel = input.appLabel,
                    title = input.title,
                    text = input.text,
                    category = input.category,
                    channelId = input.channelId,
                    postedAt = input.postedAt,
                    action = journaled,
                    reason = decision.reason,
                    source = decision.source,
                    pImportant = decision.pImportant,
                    createdAt = clock.millis(),
                    datasetId = datasetId,
                ),
            )
            val result = if (snoozeMs != null) {
                actuator.snooze(input.key, snoozeMs)
                PipelineOutcome.SNOOZED
            } else {
                actuator.cancel(input.key)
                PipelineOutcome.REMOVED
            }
            countSafely(result)
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PipelineOutcome.KEPT
        }
    }

    private suspend fun countSafely(outcome: PipelineOutcome) {
        try {
            counters.increment(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The counter is cosmetic and never changes the decision.
        }
    }

    /** Own, ongoing, foreground-service, group-summary and empty notifications are never touched. */
    private fun passesPreFilter(i: NotificationInput): Boolean =
        i.packageName != ownPackage &&
            !i.isOngoing &&
            !i.isForegroundService &&
            !i.isGroupSummary &&
            (i.title.isNotBlank() || i.text.isNotBlank())

    private companion object {
        const val DEFAULT_SNOOZE_MS = 60 * 60 * 1000L
    }
}
