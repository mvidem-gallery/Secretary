package com.notifilter.dataset

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import com.notifilter.anonymize.SensitiveApps
import com.notifilter.classify.Action
import com.notifilter.classify.DecisionSource
import com.notifilter.data.DatasetRecord
import com.notifilter.data.JournalDao
import com.notifilter.data.JournalEntry
import com.notifilter.data.repo.AppSettings
import com.notifilter.data.repo.AppSettingsRepository
import com.notifilter.data.repo.SettingsSource
import com.notifilter.notify.DatasetNotifier
import com.notifilter.notify.SummaryNotifier
import com.notifilter.work.DailySummary
import com.notifilter.work.JournalCleanup
import com.notifilter.work.SummaryTiming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.random.Random

class FakeSettings(initial: AppSettings = AppSettings()) : SettingsSource {
    val state = MutableStateFlow(initial)
    var milestone = false
    override fun observe(): Flow<AppSettings> = state
    override suspend fun current() = state.value
    override suspend fun setRemoveSilently(value: Boolean) { state.value = state.value.copy(removeSilently = value) }
    override suspend fun setDailySummary(enabled: Boolean, minuteOfDay: Int) {
        state.value = state.value.copy(dailySummaryEnabled = enabled, dailySummaryMinute = minuteOfDay)
    }
    override suspend fun setJournalRetentionDays(days: Int) { state.value = state.value.copy(journalRetentionDays = days) }
    override suspend fun setNextBatchSize(size: Int) { state.value = state.value.copy(nextBatchSize = size) }
    override suspend fun startNextBatch(labeledSoFar: Int) {
        val s = state.value
        state.value = s.copy(labelingTarget = maxOf(s.labelingTarget, labeledSoFar) + s.nextBatchSize)
    }
    override suspend fun resetLabelingProgress() {
        state.value = state.value.copy(labelingTarget = AppSettingsRepository.DATASET_TARGET)
        milestone = false
    }
    override suspend fun isMilestoneNotified() = milestone
    override suspend fun setMilestoneNotified(value: Boolean) { milestone = value }
}

class FakeJournalDao : JournalDao {
    val rows = mutableListOf<JournalEntry>()
    override suspend fun insert(entry: JournalEntry): Long { rows += entry; return rows.size.toLong() }
    override fun observeAll(): Flow<List<JournalEntry>> = MutableStateFlow(rows.toList())
    override suspend fun getById(id: Long) = rows.firstOrNull { it.id == id }
    override suspend fun deleteOlderThan(before: Long): Int {
        val n = rows.count { it.createdAt < before }
        rows.removeAll { it.createdAt < before }
        return n
    }
    override suspend fun getSince(since: Long) = rows.filter { it.createdAt >= since }
}

private fun record(
    id: String,
    decision: String = "KEEP",
    weak: Int? = null,
    source: String? = null,
    manual: Int? = null,
    postedAt: Long = 1_000,
    sensitive: Boolean = false,
    unsafe: Boolean = false,
    category: String? = "promo",
) = DatasetRecord(
    id = id, dedupHash = "h$id", packageName = "com.shop", appLabel = "Shop", category = category, channelId = "marketing",
    anonTitle = "Shop", anonText = "Sale $id", postedAt = postedAt, ruleDecision = decision, ruleReason = "r",
    weakLabel = weak, weakLabelSource = source, manualLabel = manual, sensitive = sensitive, unsafe = unsafe,
    duplicates = 3,
)

private fun journal(action: Action, createdAt: Long) = JournalEntry(
    notificationKey = "k", packageName = "p", appLabel = "P", title = "t", text = "x", category = null, channelId = null,
    postedAt = createdAt, action = action, reason = "r", source = DecisionSource.RULE, pImportant = null, createdAt = createdAt,
)

class LabelingQueueTest {
    @Test
    fun `doubtful records come first then the rest, newest first`() {
        val confidentKeep = record("a", "KEEP", 1, "rule", postedAt = 5_000)
        val unsure = record("b", "KEEP", null, null, postedAt = 1_000)
        val swipedKept = record("c", "KEEP", 0, "behavior_swipe", postedAt = 2_000)
        val clickedRemoved = record("d", "REMOVE", 1, "behavior_click", postedAt = 3_000)
        val confidentRemove = record("e", "REMOVE", 0, "rule", postedAt = 4_000)
        val ids = LabelingQueue.order(listOf(confidentKeep, unsure, swipedKept, clickedRemoved, confidentRemove)).map { it.id }
        assertEquals(listOf("d", "c", "b", "a", "e"), ids)
    }

    @Test
    fun `label skip and undo walk the queue`() = runBlocking {
        val dao = FakeDatasetDao()
        dao.rows += record("a", weak = null, postedAt = 3_000)
        dao.rows += record("b", weak = null, postedAt = 2_000)
        dao.rows += record("c", "REMOVE", 0, "rule", postedAt = 9_000)
        val repo = LabelingRepository(dao, DatasetRepository(dao, SensitiveApps(emptySet())), FakeSettings(), MutableClock(50_000))

        assertEquals("a", repo.observe().first().current?.id)
        repo.skip("a")
        assertEquals("b", repo.observe().first().current?.id)
        assertTrue(repo.label("b", important = true))
        // Skipped "a" goes to the end, behind the non-doubtful "c".
        assertEquals("c", repo.observe().first().current?.id)
        val st = repo.observe().first()
        assertEquals(1, st.labeled)
        assertEquals(1, st.important)
        assertTrue(st.canUndo)

        assertTrue(repo.undoLast())
        assertEquals("b", repo.observe().first().current?.id)
        assertNull(dao.rows.first { it.id == "b" }.manualLabel)
        assertFalse(repo.undoLast())
    }

    @Test
    fun `finished when the labeling target is reached and next batch raises it by 150`() = runBlocking {
        val dao = FakeDatasetDao()
        repeat(3) { dao.rows += record("r$it", postedAt = it.toLong()) }
        val settings = FakeSettings(AppSettings(labelingTarget = 2))
        val repo = LabelingRepository(dao, DatasetRepository(dao, SensitiveApps(emptySet())), settings, MutableClock(1))
        repo.label("r0", true)
        repo.label("r1", false)
        val done = repo.observe().first()
        assertTrue(done.finished)
        assertEquals(1, done.important)
        assertEquals(1, done.noise)
        repo.startNextBatch()
        assertEquals(152, settings.state.value.labelingTarget)
        assertEquals("r2", repo.observe().first().current?.id)
    }
}

class ExportTest {
    private val exporter = { dao: FakeDatasetDao -> DatasetExporter(dao, MutableClock(0)) }

    @Test
    fun `a row has exactly the contract field names`() = runBlocking {
        val dao = FakeDatasetDao()
        dao.rows += record("x1", "REMOVE", 0, "rule", manual = 0, postedAt = 1_765_000_000_000)
        val out = ByteArrayOutputStream()
        assertEquals(1, exporter(dao).write(out))
        val lines = out.toString(Charsets.UTF_8).trimEnd('\n').split("\n")
        assertEquals(1, lines.size)
        val obj = Json.parseToJsonElement(lines[0]).jsonObject
        assertEquals(
            setOf(
                "id", "app", "app_label", "category", "channel", "title", "text", "posted_at", "label", "label_source",
                "weight", "duplicates", "rule_decision", "schema_version",
            ),
            obj.keys,
        )
        assertEquals("x1", obj["id"]!!.jsonPrimitive.content)
        assertEquals("com.shop", obj["app"]!!.jsonPrimitive.content)
        assertEquals("promo", obj["category"]!!.jsonPrimitive.content)
        assertEquals("marketing", obj["channel"]!!.jsonPrimitive.content)
        assertEquals(1_765_000_000_000, obj["posted_at"]!!.jsonPrimitive.content.toLong())
        assertEquals(0, obj["label"]!!.jsonPrimitive.int)
        assertEquals("manual", obj["label_source"]!!.jsonPrimitive.content)
        assertEquals("1.0", obj["weight"]!!.jsonPrimitive.content)
        assertEquals(3, obj["duplicates"]!!.jsonPrimitive.int)
        assertEquals("REMOVE", obj["rule_decision"]!!.jsonPrimitive.content)
        assertEquals(1, obj["schema_version"]!!.jsonPrimitive.int)
    }

    @Test
    fun `null category and channel stay as null`() = runBlocking {
        val dao = FakeDatasetDao()
        dao.rows += record("n", manual = 1, category = null).copy(channelId = null)
        val out = ByteArrayOutputStream()
        exporter(dao).write(out)
        val text = out.toString(Charsets.UTF_8)
        assertTrue(text.contains("\"category\":null"))
        assertTrue(text.contains("\"channel\":null"))
    }

    @Test
    fun `priority manual over rule over behavior`() = runBlocking {
        val dao = FakeDatasetDao()
        dao.rows += record("m", "KEEP", 1, "rule", manual = 0, postedAt = 1)
        dao.rows += record("r", "KEEP", 1, "rule", postedAt = 2)
        dao.rows += record("c", "KEEP", 1, "behavior_click", postedAt = 3)
        dao.rows += record("s", "KEEP", 0, "behavior_swipe", postedAt = 4)
        dao.rows += record("u", "KEEP", null, null, postedAt = 5)
        val rows = exporter(dao).rows(ExportOptions(manualOnly = false)).associateBy { it.id }
        assertEquals(setOf("m", "r", "c", "s"), rows.keys)
        assertEquals(Triple(0, "manual", 1.0), rows["m"]!!.let { Triple(it.label, it.labelSource, it.weight) })
        assertEquals(Triple(1, "rule", 0.6), rows["r"]!!.let { Triple(it.label, it.labelSource, it.weight) })
        assertEquals(Triple(1, "behavior_click", 0.4), rows["c"]!!.let { Triple(it.label, it.labelSource, it.weight) })
        assertEquals(Triple(0, "behavior_swipe", 0.4), rows["s"]!!.let { Triple(it.label, it.labelSource, it.weight) })
    }

    @Test
    fun `default options export manual labels only and skip sensitive and unsafe`() = runBlocking {
        val dao = FakeDatasetDao()
        dao.rows += record("ok", manual = 1)
        dao.rows += record("weak", "KEEP", 1, "rule")
        dao.rows += record("sens", manual = 1, sensitive = true)
        dao.rows += record("uns", manual = 0, unsafe = true)
        val e = exporter(dao)
        assertEquals(listOf("ok"), e.rows().map { it.id })
        assertEquals(setOf("ok", "sens"), e.rows(ExportOptions(includeSensitive = true)).map { it.id }.toSet())
        assertEquals(setOf("ok", "uns"), e.rows(ExportOptions(includeUnsafe = true)).map { it.id }.toSet())
        assertEquals(setOf("ok", "weak"), e.rows(ExportOptions(manualOnly = false)).map { it.id }.toSet())
    }

    @Test
    fun `preview is five rows from the exported set`() = runBlocking {
        val dao = FakeDatasetDao()
        repeat(20) { dao.rows += record("p$it", manual = 1, postedAt = it.toLong()) }
        val e = exporter(dao)
        val preview = e.preview(random = Random(7))
        assertEquals(5, preview.size)
        assertEquals(5, preview.map { it.id }.toSet().size)
        assertEquals(3, exporter(FakeDatasetDao().also { d -> repeat(3) { d.rows += record("q$it", manual = 1) } }).preview().size)
    }

    @Test
    fun `file name uses local time`() {
        val e = exporter(FakeDatasetDao())
        val t = ZonedDateTime.of(2026, 12, 7, 9, 5, 0, 0, ZoneOffset.UTC)
        assertEquals("notifilter_dataset_20261207_0905.jsonl", e.fileName(t))
    }
}

class MilestoneTest {
    private class CountingNotifier(var canShow: Boolean = true) : DatasetNotifier {
        var shown = 0
        override fun showMilestone(): Boolean { if (canShow) shown++; return canShow }
        override fun showLabelingReminder() = true
    }

    @Test
    fun `notifies once at 1000 and never again`() = runBlocking {
        val notifier = CountingNotifier()
        val settings = FakeSettings()
        val checker = MilestoneChecker(FakeDatasetDao(), settings, notifier)
        assertFalse(checker.onUniqueCount(999))
        assertTrue(checker.onUniqueCount(1000))
        assertFalse(checker.onUniqueCount(1001))
        assertFalse(checker.onUniqueCount(1500))
        assertEquals(1, notifier.shown)
        assertTrue(settings.milestone)
    }

    @Test
    fun `a notification that could not be shown does not use up the flag`() = runBlocking {
        val notifier = CountingNotifier(canShow = false)
        val settings = FakeSettings()
        val checker = MilestoneChecker(FakeDatasetDao(), settings, notifier)
        assertFalse(checker.onUniqueCount(1010))
        assertFalse(settings.milestone)
        notifier.canShow = true
        assertTrue(checker.onUniqueCount(1011))
        assertEquals(1, notifier.shown)
    }
}

class RetentionAndSummaryTest {
    private val day = 24L * 60 * 60 * 1000

    @Test
    fun `cleanup deletes only rows older than the retention`() = runBlocking {
        val now = 100 * day
        val dao = FakeJournalDao()
        dao.rows += journal(Action.REMOVE, now - 8 * day)
        dao.rows += journal(Action.REMOVE, now - 6 * day)
        val cleanup = JournalCleanup(dao, FakeSettings(AppSettings(journalRetentionDays = 7)), MutableClock(now))
        assertEquals(1, cleanup.run())
        assertEquals(1, dao.rows.size)

        val one = JournalCleanup(dao, FakeSettings(AppSettings(journalRetentionDays = 1)), MutableClock(now))
        assertEquals(1, one.run())
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun `a labeling target stored below 1000 is raised to 1000`() = runBlocking {
        val tmp = TemporaryFolder().also { it.create() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) { tmp.newFile("t.preferences_pb").also { it.delete() } }
            store.edit { it[intPreferencesKey("labeling_target")] = 500 }
            val repo = AppSettingsRepository(store)
            assertEquals(1000, repo.current().labelingTarget)
            repo.startNextBatch(labeledSoFar = 120)
            assertEquals(1150, repo.current().labelingTarget)
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `retention accepts only 1, 7 or 30 days and the milestone flag persists`() = runBlocking {
        val tmp = TemporaryFolder().also { it.create() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) { tmp.newFile("s.preferences_pb").also { it.delete() } }
            val repo = AppSettingsRepository(store)
            assertEquals(7, repo.current().journalRetentionDays)
            repo.setJournalRetentionDays(30)
            assertEquals(30, repo.current().journalRetentionDays)
            repo.setJournalRetentionDays(5)
            assertEquals(7, repo.current().journalRetentionDays)
            repo.setDailySummary(true, 20 * 60 + 30)
            assertEquals(true to 1230, repo.observe().map { it.dailySummaryEnabled to it.dailySummaryMinute }.first())
            repo.setRemoveSilently(true)
            assertTrue(repo.current().removeSilently)
            assertFalse(repo.isMilestoneNotified())
            repo.setMilestoneNotified(true)
            assertTrue(repo.isMilestoneNotified())
            repo.startNextBatch(labeledSoFar = 1000)
            assertEquals(1150, repo.current().labelingTarget)
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `summary counts today's removed and snoozed and stays silent on an empty day`() = runBlocking {
        val now = ZonedDateTime.of(2026, 12, 7, 21, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val clock = MutableClock(now)
        val dao = FakeJournalDao()
        val posted = mutableListOf<Pair<Int, Int>>()
        val notifier = SummaryNotifier { r, s -> posted += r to s; true }
        val summary = DailySummary(dao, notifier, clock)
        assertFalse(summary.run())

        dao.rows += journal(Action.REMOVE, now - 1000)
        dao.rows += journal(Action.REMOVE, now - 2000)
        dao.rows += journal(Action.SNOOZE, now - 3000)
        dao.rows += journal(Action.REMOVE, now - 2 * day) // yesterday
        assertTrue(summary.run())
        assertEquals(listOf(2 to 1), posted)
    }

    @Test
    fun `summary delay is until the next occurrence of the chosen time`() {
        val now = ZonedDateTime.ofInstant(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC)
        assertEquals(11 * 60L, SummaryTiming.initialDelay(now, 21 * 60).toMinutes())
        assertEquals(23 * 60L, SummaryTiming.initialDelay(now, 9 * 60).toMinutes())
        assertEquals(24 * 60L, SummaryTiming.initialDelay(now, 10 * 60).toMinutes())
    }
}
