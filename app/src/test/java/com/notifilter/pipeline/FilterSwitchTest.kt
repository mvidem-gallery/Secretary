package com.notifilter.pipeline

import com.notifilter.anonymize.AnonymizedText
import com.notifilter.anonymize.PassThroughAnonymizer
import com.notifilter.anonymize.SensitiveApps
import com.notifilter.classify.Action
import com.notifilter.classify.Classifier
import com.notifilter.classify.Decision
import com.notifilter.classify.DecisionSource
import com.notifilter.classify.NotificationInput
import com.notifilter.classify.RuleSettings
import com.notifilter.data.AppStats
import com.notifilter.data.AppStatsDao
import com.notifilter.data.remote.testStore
import com.notifilter.data.repo.DataStoreDailyCounters
import com.notifilter.data.repo.DayCounts
import com.notifilter.dataset.DatasetRepository
import com.notifilter.dataset.FakeDatasetDao
import com.notifilter.dataset.FakeJournalDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class FilterSwitchTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Actuator : NotificationActuator {
        val calls = mutableListOf<String>()
        override fun cancel(key: String) { calls += "cancel" }
        override fun snooze(key: String, durationMs: Long) { calls += "snooze" }
    }

    private class NoStats : AppStatsDao {
        override suspend fun get(packageName: String): AppStats? = null
        override fun observeAll(): Flow<List<AppStats>> = MutableStateFlow(emptyList())
        override suspend fun insertIfAbsent(stats: AppStats) = Unit
        override suspend fun bumpShown(packageName: String, label: String, now: Long) = Unit
        override suspend fun bumpClicked(packageName: String) = Unit
        override suspend fun bumpSwiped(packageName: String) = Unit
        override suspend fun bumpRestored(packageName: String) = Unit
    }

    private val clock = Clock.fixed(Instant.parse("2026-12-06T12:00:00Z"), ZoneOffset.UTC)
    private val journal = FakeJournalDao()
    private val dataset = FakeDatasetDao()
    private val actuator = Actuator()
    private val counters = FakeCounters()
    private var settings = RuleSettings(emptyList(), emptyList())
    private var decision = Decision(Action.REMOVE, null, "r", DecisionSource.RULE, true)
    private val classifier = object : Classifier {
        override suspend fun classify(input: NotificationInput, anon: AnonymizedText) = decision
    }

    private fun pipeline() = FilterPipeline(
        PassThroughAnonymizer(), classifier, { settings }, journal, NoStats(),
        DatasetRepository(dataset, SensitiveApps(emptySet())), clock, counters, "com.notifilter",
    )

    private fun input(key: String = "k") =
        NotificationInput(key, "com.shop", "Shop", "T$key", "Sale", null, null, 1L, false)

    @Test fun `filter on is the default and removes`() = runTest {
        assertTrue(settings.filterEnabled)
        assertEquals(PipelineOutcome.REMOVED, pipeline().process(input(), actuator))
        assertEquals(listOf("cancel"), actuator.calls)
        assertEquals(1, journal.rows.size)
        assertEquals(DayCounts(kept = 0, removed = 1, snoozed = 0), counters.state.value)
    }

    @Test fun `filter off keeps everything, no journal, dataset still recorded`() = runTest {
        settings = settings.copy(filterEnabled = false)
        assertEquals(PipelineOutcome.KEPT, pipeline().process(input(), actuator))
        decision = Decision(Action.SNOOZE, null, "q", DecisionSource.RULE, true, snoozeMs = 5L)
        assertEquals(PipelineOutcome.KEPT, pipeline().process(input("k2"), actuator))
        assertTrue(actuator.calls.isEmpty())
        assertTrue(journal.rows.isEmpty())
        assertEquals(2, dataset.rows.size)
        assertEquals(listOf("REMOVE", "SNOOZE"), dataset.rows.map { it.ruleDecision })
        assertEquals(DayCounts(kept = 2), counters.state.value)
    }

    @Test fun `snooze counts as snoozed and counter failure never changes the decision`() = runTest {
        decision = Decision(Action.SNOOZE, null, "q", DecisionSource.RULE, true, snoozeMs = 5L)
        pipeline().process(input(), actuator)
        assertEquals(DayCounts(snoozed = 1), counters.state.value)
        counters.fail = true
        assertEquals(PipelineOutcome.SNOOZED, pipeline().process(input("k2"), actuator))
        assertEquals(listOf("snooze", "snooze"), actuator.calls)
    }

    @Test fun `skipped notifications are not counted`() = runTest {
        pipeline().process(NotificationInput("k", "com.notifilter", "Me", "T", "x", null, null, 1L, false), actuator)
        assertEquals(DayCounts(), counters.state.value)
    }

    @Test fun `datastore counters accumulate per day and reset at local midnight`() = runTest {
        var now = Instant.parse("2026-12-06T10:00:00Z")
        val moving = object : Clock() {
            override fun getZone(): ZoneId = ZoneOffset.UTC
            override fun withZone(zone: ZoneId?): Clock = this
            override fun instant(): Instant = now
        }
        val c = DataStoreDailyCounters(testStore(tmp.root), moving)
        c.increment(PipelineOutcome.KEPT)
        c.increment(PipelineOutcome.KEPT)
        c.increment(PipelineOutcome.REMOVED)
        c.increment(PipelineOutcome.SNOOZED)
        c.increment(PipelineOutcome.SKIPPED)
        assertEquals(DayCounts(2, 1, 1), c.observeToday().first())
        now = Instant.parse("2026-12-06T23:59:59Z")
        assertEquals(DayCounts(2, 1, 1), c.observeToday().first())
        now = Instant.parse("2026-12-07T00:00:01Z")
        assertEquals(DayCounts(), c.observeToday().first())
        c.increment(PipelineOutcome.REMOVED)
        assertEquals(DayCounts(0, 1, 0), c.observeToday().first())
    }
}
