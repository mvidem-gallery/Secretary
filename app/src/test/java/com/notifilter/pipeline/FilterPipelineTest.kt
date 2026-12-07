package com.notifilter.pipeline

import com.notifilter.anonymize.AnonymizedText
import com.notifilter.anonymize.PassThroughAnonymizer
import com.notifilter.classify.Action
import com.notifilter.classify.Classifier
import com.notifilter.classify.Decision
import com.notifilter.classify.DecisionSource
import com.notifilter.classify.NotificationInput
import com.notifilter.classify.RuleSettings
import com.notifilter.data.AppStats
import com.notifilter.data.AppStatsDao
import com.notifilter.data.JournalDao
import com.notifilter.data.JournalEntry
import com.notifilter.data.AppMode
import com.notifilter.anonymize.SensitiveApps
import com.notifilter.dataset.DatasetRepository
import com.notifilter.dataset.FakeDatasetDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class FilterPipelineTest {

    private class FakeJournal(var failInsert: Boolean = false) : JournalDao {
        val rows = mutableListOf<JournalEntry>()
        override suspend fun insert(entry: JournalEntry): Long {
            if (failInsert) error("db down")
            rows += entry.copy(id = rows.size + 1L)
            return rows.size.toLong()
        }
        override fun observeAll(): Flow<List<JournalEntry>> = MutableStateFlow(rows.toList())
        override suspend fun getById(id: Long) = rows.firstOrNull { it.id == id }
        override suspend fun deleteOlderThan(before: Long) = 0
        override suspend fun getSince(since: Long) = rows.filter { it.createdAt >= since }
    }

    private class FakeStats : AppStatsDao {
        val posted = mutableListOf<String>()
        override suspend fun get(packageName: String): AppStats? = null
        override fun observeAll(): Flow<List<AppStats>> = MutableStateFlow(emptyList())
        override suspend fun insertIfAbsent(stats: AppStats) = Unit
        override suspend fun bumpShown(packageName: String, label: String, now: Long) {
            posted += packageName
        }
        override suspend fun bumpClicked(packageName: String) = Unit
        override suspend fun bumpSwiped(packageName: String) = Unit
        override suspend fun bumpRestored(packageName: String) = Unit
    }

    private class FakeActuator : NotificationActuator {
        val calls = mutableListOf<String>()
        override fun cancel(key: String) { calls += "cancel:$key" }
        override fun snooze(key: String, durationMs: Long) { calls += "snooze:$key:$durationMs" }
    }

    private val dataset = FakeDatasetDao()
    private val journal = FakeJournal()
    private val stats = FakeStats()
    private val actuator = FakeActuator()
    private var decision = Decision(Action.KEEP, null, "r", DecisionSource.RULE, true)
    private var classifierError: Exception? = null
    private var settings = RuleSettings(emptyList(), emptyList())

    private val clock = Clock.fixed(Instant.parse("2026-12-06T12:00:00Z"), ZoneOffset.UTC)
    private val classifier = object : Classifier {
        override suspend fun classify(input: NotificationInput, anon: AnonymizedText): Decision {
            classifierError?.let { throw it }
            return decision
        }
    }

    private fun pipeline() = FilterPipeline(
        PassThroughAnonymizer(), classifier, { settings }, journal, stats,
        DatasetRepository(dataset, SensitiveApps(setOf("com.bank"))), clock, FakeCounters(), "com.notifilter",
    )

    private fun input(
        pkg: String = "com.shop",
        title: String = "Shop",
        text: String = "Sale",
        ongoing: Boolean = false,
        fgs: Boolean = false,
        summary: Boolean = false,
    ) = NotificationInput("key1", pkg, "Shop", title, text, null, null, 5L, false, ongoing, fgs, summary)

    @Test fun `keep does nothing and writes no journal`() = runTest {
        assertEquals(PipelineOutcome.KEPT, pipeline().process(input(), actuator))
        assertTrue(actuator.calls.isEmpty())
        assertTrue(journal.rows.isEmpty())
        assertEquals(listOf("com.shop"), stats.posted)
    }

    @Test fun `remove cancels and journals original text`() = runTest {
        decision = Decision(Action.REMOVE, null, "Слово «знижк»", DecisionSource.RULE, true)
        assertEquals(PipelineOutcome.REMOVED, pipeline().process(input(text = "Знижка"), actuator))
        assertEquals(listOf("cancel:key1"), actuator.calls)
        val row = journal.rows.single()
        assertEquals("Знижка", row.text)
        assertEquals(Action.REMOVE, row.action)
        assertEquals("Слово «знижк»", row.reason)
    }

    @Test fun `remove with snooze setting snoozes and journals SNOOZE`() = runTest {
        settings = settings.copy(removeSnoozeMinutes = 30)
        decision = Decision(Action.REMOVE, null, "r", DecisionSource.RULE, true)
        assertEquals(PipelineOutcome.SNOOZED, pipeline().process(input(), actuator))
        assertEquals(listOf("snooze:key1:1800000"), actuator.calls)
        assertEquals(Action.SNOOZE, journal.rows.single().action)
    }

    @Test fun `snooze decision uses its own duration`() = runTest {
        decision = Decision(Action.SNOOZE, null, "Тихі години", DecisionSource.RULE, true, snoozeMs = 12345L)
        assertEquals(PipelineOutcome.SNOOZED, pipeline().process(input(), actuator))
        assertEquals(listOf("snooze:key1:12345"), actuator.calls)
    }

    @Test fun `pre-filter skips own ongoing foreground summary and empty`() = runTest {
        decision = Decision(Action.REMOVE, null, "r", DecisionSource.RULE, true)
        val p = pipeline()
        for (i in listOf(
            input(pkg = "com.notifilter"), input(ongoing = true), input(fgs = true),
            input(summary = true), input(title = " ", text = ""),
        )) {
            assertEquals(PipelineOutcome.SKIPPED, p.process(i, actuator))
        }
        assertTrue(actuator.calls.isEmpty())
        assertTrue(journal.rows.isEmpty())
        assertTrue(stats.posted.isEmpty())
    }

    @Test fun `classifier failure keeps`() = runTest {
        classifierError = IllegalStateException("boom")
        assertEquals(PipelineOutcome.KEPT, pipeline().process(input(), actuator))
        assertTrue(actuator.calls.isEmpty())
    }

    @Test fun `journal failure keeps and never cancels`() = runTest {
        journal.failInsert = true
        decision = Decision(Action.REMOVE, null, "r", DecisionSource.RULE, true)
        assertEquals(PipelineOutcome.KEPT, pipeline().process(input(), actuator))
        assertTrue(actuator.calls.isEmpty())
    }

    @Test fun `every notification that passes the pre-filter goes into the dataset`() = runTest {
        val p = pipeline()
        p.process(input(), actuator) // KEEP
        decision = Decision(Action.REMOVE, null, "r", DecisionSource.RULE, true)
        p.process(NotificationInput("key2", "com.shop", "Shop", "Other", "Text", null, null, 6L, false), actuator)
        p.process(input(ongoing = true), actuator) // skipped by the pre-filter
        assertEquals(2, dataset.rows.size)
        assertEquals(listOf("KEEP", "REMOVE"), dataset.rows.map { it.ruleDecision })
    }

    @Test fun `same text again only raises duplicates and the journal links to the record`() = runTest {
        decision = Decision(Action.REMOVE, null, "r", DecisionSource.RULE, true)
        val p = pipeline()
        p.process(input(), actuator)
        p.process(input(), actuator)
        assertEquals(1, dataset.rows.size)
        assertEquals(2, dataset.rows.single().duplicates)
        assertEquals(dataset.rows.single().id, journal.rows[0].datasetId)
        assertEquals(dataset.rows.single().id, journal.rows[1].datasetId)
    }

    @Test fun `apps in Always mode are stored as sensitive, as are listed bank apps`() = runTest {
        settings = settings.copy(appModes = mapOf("com.shop" to AppMode.ALWAYS))
        val p = pipeline()
        p.process(input(), actuator)
        p.process(input(pkg = "com.bank"), actuator)
        p.process(input(pkg = "com.other"), actuator)
        assertEquals(listOf(true, true, false), dataset.rows.map { it.sensitive })
    }

    @Test fun `dataset failure never changes the decision`() = runTest {
        dataset.failInsert = true
        decision = Decision(Action.REMOVE, null, "r", DecisionSource.RULE, true)
        assertEquals(PipelineOutcome.REMOVED, pipeline().process(input(), actuator))
        assertEquals(listOf("cancel:key1"), actuator.calls)
        assertEquals(null, journal.rows.single().datasetId)
    }
}
