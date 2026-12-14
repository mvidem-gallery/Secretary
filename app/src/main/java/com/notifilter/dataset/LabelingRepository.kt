package com.notifilter.dataset

import com.notifilter.data.DatasetDao
import com.notifilter.data.DatasetRecord
import com.notifilter.data.repo.SettingsSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/** One card of the labeling screen (spec 7.4). Text is the anonymized text. */
data class LabelingCard(
    val id: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val postedAt: Long,
    /** KEEP / REMOVE / SNOOZE. */
    val ruleDecision: String,
    val ruleReason: String,
    /** True for the "doubtful first" group. */
    val doubtful: Boolean,
)

data class LabelingState(
    /** null when the batch is empty or the labeling target is reached: show "Готово". */
    val current: LabelingCard?,
    /** Records still without a manual label. */
    val remaining: Int,
    /** Progress bar: [labeled] / [target], e.g. 124 / 1000. */
    val labeled: Int,
    val target: Int,
    val important: Int,
    val noise: Int,
    val canUndo: Boolean,
) {
    val finished: Boolean get() = current == null
}

interface LabelingSource {
    fun observe(): Flow<LabelingState>

    /** "Важливо" (swipe right) / "Шум" (swipe left). Returns false when the record does not exist. */
    suspend fun label(id: String, important: Boolean): Boolean

    /** "Пропустити": the card goes to the end of this session's queue. Not saved. */
    fun skip(id: String)

    /** "Скасувати останнє": removes the last manual label of this session and shows that card again. */
    suspend fun undoLast(): Boolean

    /** After "Готово": raise the labeling target by the next-batch size (+150 by default) and continue. */
    suspend fun startNextBatch()
}

/** Spec 7.4 order: doubtful records first, the rest after. Newest first inside each group. */
object LabelingQueue {
    /**
     * Doubtful: the rule was not confident (no weak label), or the behaviour label disagrees with the rule
     * decision (a click on a removed one, a swipe of a kept one), or there is no label at all.
     */
    fun isDoubtful(r: DatasetRecord): Boolean {
        val weak = r.weakLabel ?: return true
        return when (r.ruleDecision) {
            "KEEP" -> weak == 0
            "REMOVE" -> weak == 1
            else -> false
        }
    }

    fun order(records: List<DatasetRecord>): List<DatasetRecord> =
        records.sortedWith(
            compareBy<DatasetRecord> { if (isDoubtful(it)) 0 else 1 }
                .thenByDescending { it.postedAt }
                .thenBy { it.id },
        )
}

/**
 * Session state (skipped cards, undo stack) lives in memory; the labels themselves are saved at once, so leaving
 * the screen keeps all progress (spec 7.4).
 */
@Singleton
class LabelingRepository @Inject constructor(
    private val dao: DatasetDao,
    private val dataset: DatasetRepository,
    private val settings: SettingsSource,
    private val clock: Clock,
) : LabelingSource {
    private val skipped = MutableStateFlow<List<String>>(emptyList())
    private val undoStack = MutableStateFlow<List<String>>(emptyList())
    private val pinned = MutableStateFlow<String?>(null)

    override fun observe(): Flow<LabelingState> = combine(
        dao.observeUnlabeled(),
        dao.observeManualCount(),
        dao.observeManualCount(1),
        dao.observeManualCount(0),
        settings.observe(),
    ) { unlabeled, manual, important, noise, s -> Snapshot(unlabeled, manual, important, noise, s.labelingTarget) }
        .combine(combine(skipped, undoStack, pinned) { a, b, c -> Triple(a, b, c) }) { snap, (skip, undo, pin) ->
            val ordered = LabelingQueue.order(snap.unlabeled)
            val skipSet = skip.toSet()
            val queue = ordered.filter { it.id !in skipSet } +
                skip.mapNotNull { id -> ordered.firstOrNull { it.id == id } }
            val first = queue.firstOrNull { it.id == pin } ?: queue.firstOrNull()
            val reached = snap.manual >= snap.target
            LabelingState(
                current = if (reached) null else first?.toCard(),
                remaining = snap.unlabeled.size,
                labeled = snap.manual,
                target = snap.target,
                important = snap.important,
                noise = snap.noise,
                canUndo = undo.isNotEmpty(),
            )
        }

    override suspend fun label(id: String, important: Boolean): Boolean {
        if (!dataset.setManualLabel(id, important, clock.millis())) return false
        undoStack.update { it + id }
        skipped.update { it - id }
        if (pinned.value == id) pinned.value = null
        return true
    }

    override fun skip(id: String) {
        skipped.update { (it - id) + id }
        if (pinned.value == id) pinned.value = null
    }

    override suspend fun undoLast(): Boolean {
        val id = undoStack.value.lastOrNull() ?: return false
        undoStack.update { it.dropLast(1) }
        dao.clearManualLabel(id)
        skipped.update { it - id }
        pinned.value = id
        return true
    }

    override suspend fun startNextBatch() {
        settings.startNextBatch(dao.observeManualCount().first())
        skipped.value = emptyList()
    }

    /** The record was deleted: drop it from the skipped list, the undo stack and the pinned card. */
    fun forget(id: String) {
        skipped.update { it - id }
        undoStack.update { it - id }
        if (pinned.value == id) pinned.value = null
    }

    /** The dataset was cleared: empty the session queue (skipped cards, undo stack). */
    fun resetSession() {
        skipped.value = emptyList()
        undoStack.value = emptyList()
        pinned.value = null
    }

    private class Snapshot(
        val unlabeled: List<DatasetRecord>,
        val manual: Int,
        val important: Int,
        val noise: Int,
        val target: Int,
    )

    private fun DatasetRecord.toCard() = LabelingCard(
        id = id,
        packageName = packageName,
        appLabel = appLabel,
        title = anonTitle,
        text = anonText,
        postedAt = postedAt,
        ruleDecision = ruleDecision,
        ruleReason = ruleReason,
        doubtful = LabelingQueue.isDoubtful(this),
    )
}
