package com.notifilter.pipeline

import com.notifilter.anonymize.PassThroughAnonymizer
import com.notifilter.anonymize.SensitiveApps
import com.notifilter.classify.Action
import com.notifilter.classify.HeuristicScorer
import com.notifilter.classify.KeywordLists
import com.notifilter.classify.NotificationInput
import com.notifilter.classify.RuleClassifier
import com.notifilter.classify.RuleSettings
import com.notifilter.data.AppStats
import com.notifilter.data.AppStatsDao
import com.notifilter.data.DatasetRecord
import com.notifilter.dataset.DatasetExporter
import com.notifilter.dataset.DatasetRepository
import com.notifilter.dataset.FakeDatasetDao
import com.notifilter.dataset.FakeJournalDao
import com.notifilter.dataset.MutableClock
import com.notifilter.dataset.debug.DebugCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant

/** Spec 13 and 15 items that unit tests can prove: real rules and the real pipeline, fake Android edges. */
class SpecCriteriaTest {

    private class Stats(var value: AppStats? = null) : AppStatsDao {
        override suspend fun get(packageName: String) = value
        override fun observeAll(): Flow<List<AppStats>> = emptyFlow()
        override suspend fun insertIfAbsent(stats: AppStats) = Unit
        override suspend fun bumpShown(packageName: String, label: String, now: Long) = Unit
        override suspend fun bumpClicked(packageName: String) = Unit
        override suspend fun bumpSwiped(packageName: String) = Unit
        override suspend fun bumpRestored(packageName: String) = Unit
    }

    private class Actuator : NotificationActuator {
        val cancelled = mutableListOf<String>()
        val snoozed = mutableListOf<String>()
        override fun cancel(key: String) { cancelled += key }
        override fun snooze(key: String, durationMs: Long) { snoozed += key }
    }

    private val keywords = KeywordLists.parse(File("src/main/res/raw/default_keywords.json").readText(Charsets.UTF_8))
    private val clock = MutableClock(Instant.parse("2026-12-06T12:00:00Z").toEpochMilli())
    private val stats = Stats()
    private val journal = FakeJournalDao()
    private val dataset = FakeDatasetDao()
    private val actuator = Actuator()
    private val settings = RuleSettings(keywords.green, keywords.red)

    private val pipeline = FilterPipeline(
        PassThroughAnonymizer(),
        RuleClassifier({ settings }, stats, clock),
        { settings }, journal, stats,
        DatasetRepository(dataset, SensitiveApps(emptySet())), clock, "com.notifilter",
    )

    /** What the listener's `extract` produces from a StatusBarNotification, without Android. */
    private fun sbn(
        key: String, pkg: String, title: String, text: String,
        category: String? = null, channel: String? = null, fromContact: Boolean = false,
    ) = NotificationInput(key, pkg, pkg, title, text, category, channel, 1L, fromContact)

    private suspend fun cancelled(i: NotificationInput): Boolean {
        pipeline.process(i, actuator)
        return i.key in actuator.cancelled
    }

    // ---- spec 15: promo removed; codes, calls, messengers never removed ----

    @Test fun `promo is cancelled and appears in the journal with a reason`() = runTest {
        assertTrue(cancelled(sbn("p", "com.shop", "Shop", "Знижки до 50%", category = "promo")))
        assertTrue(journal.rows.single().reason.isNotBlank())
    }

    @Test fun `codes calls and messengers are never cancelled`() = runTest {
        val kept = listOf(
            sbn("code1", "com.bank", "Банк", "Ваш код підтвердження: 482913", category = "msg"),
            sbn("code2", "com.x", "Service", "Your verification code is 123456"),
            sbn("code3", "com.x", "Акція! Знижка", "Код 5566 для входу"),
            sbn("call", "com.dialer", "Дзвінок", "Знижка", category = "call"),
            sbn("alarm", "com.clock", "Будильник", "Акція", category = "alarm"),
            sbn("chat", "org.chat", "Олена", "Привіт, як справи?", category = "msg", fromContact = true),
        )
        // Even a user who swipes everything away must not lose these (heuristic only applies to unsure cases).
        stats.value = AppStats("x", "x", shown = 100, clicked = 0, swiped = 100, windowCount = 50)
        for (i in kept) assertFalse(i.key, cancelled(i))
        assertTrue(actuator.snoozed.isEmpty())
    }

    @Test fun `the ten debug notifications behave as their catalog says`() = runTest {
        for ((n, spec) in DebugCatalog.all.withIndex()) {
            val i = sbn("d$n", spec.packageName, spec.title, spec.text, category = spec.category, channel = "debug")
            assertEquals(spec.kind.name, spec.expectedAction == Action.REMOVE, cancelled(i))
        }
        assertEquals(10, dataset.rows.size)
    }

    @Test fun `our own package is still skipped by the pre-filter`() = runTest {
        assertEquals(false, cancelled(sbn("own", "com.notifilter", "Знижки", "Знижка 50%", category = "promo")))
        assertTrue(dataset.rows.isEmpty())
    }

    // ---- spec 13: JSONL against the 10.2 example ----

    private val specExample = """
        {
          "id": "4f1c…uuid",
          "app": "com.aliexpress.buyer",
          "app_label": "AliExpress",
          "category": "promo",
          "channel": "marketing",
          "title": "AliExpress",
          "text": "[ІМ'Я], знижки до [СУМА] тільки сьогодні",
          "posted_at": 1765000000000,
          "label": 0,
          "label_source": "manual",
          "weight": 1.0,
          "duplicates": 3,
          "rule_decision": "REMOVE",
          "schema_version": 1
        }
    """.trimIndent()

    @Test fun `exported line equals the 10_2 example exactly`() = runTest {
        dataset.insertIgnore(
            DatasetRecord(
                id = "4f1c…uuid", dedupHash = "h", packageName = "com.aliexpress.buyer", appLabel = "AliExpress",
                category = "promo", channelId = "marketing", anonTitle = "AliExpress",
                anonText = "[ІМ'Я], знижки до [СУМА] тільки сьогодні", postedAt = 1765000000000L,
                ruleDecision = "REMOVE", ruleReason = "r", manualLabel = 0, labeledAt = 2L,
                sensitive = false, unsafe = false, duplicates = 3,
            ),
        )
        val out = ByteArrayOutputStream()
        assertEquals(1, DatasetExporter(dataset, clock).write(out))
        val text = out.toString(Charsets.UTF_8)
        val compact = """{"id":"4f1c…uuid","app":"com.aliexpress.buyer","app_label":"AliExpress","category":"promo","channel":"marketing","title":"AliExpress","text":"[ІМ'Я], знижки до [СУМА] тільки сьогодні","posted_at":1765000000000,"label":0,"label_source":"manual","weight":1.0,"duplicates":3,"rule_decision":"REMOVE","schema_version":1}"""
        assertEquals(compact + "\n", text)
        // Same fields, same values and same order as the pretty example in the spec.
        val expected = Json.parseToJsonElement(specExample).toString()
        assertEquals(expected, Json.parseToJsonElement(text.trim()).toString())
    }

    @Test fun `null category and channel are written as null`() = runTest {
        dataset.insertIgnore(
            DatasetRecord(
                id = "i", dedupHash = "h", packageName = "p", appLabel = "P", category = null, channelId = null,
                anonTitle = "t", anonText = "x", postedAt = 1L, ruleDecision = "KEEP", ruleReason = "r",
                manualLabel = 1, sensitive = false, unsafe = false,
            ),
        )
        val out = ByteArrayOutputStream()
        DatasetExporter(dataset, clock).write(out)
        assertTrue(out.toString(Charsets.UTF_8).contains(""""category":null,"channel":null"""))
    }

    // ---- spec 5.3: the heuristic score table ----

    private fun n(category: String?, contact: Boolean = false) =
        NotificationInput("k", "p", "P", "t", "x", category, null, 1L, contact)

    private fun s(shown: Int = 0, clicked: Int = 0, swiped: Int = 0, restored: Int = 0, window: Int = 0) =
        AppStats("p", "P", shown, clicked, swiped, restored, 0L, window)

    @Test fun `heuristic score table`() {
        val rows: List<Triple<String, Int, Int>> = listOf(
            Triple("msg from contact", 40, HeuristicScorer.score(n("msg", true), null)),
            Triple("email from contact", 40, HeuristicScorer.score(n("email", true), null)),
            Triple("social from contact", 40, HeuristicScorer.score(n("social", true), null)),
            Triple("msg, not a contact", 0, HeuristicScorer.score(n("msg"), null)),
            Triple("promo", -40, HeuristicScorer.score(n("promo"), null)),
            Triple("opened 50%", 30, HeuristicScorer.score(n(null), s(shown = 10, clicked = 5))),
            Triple("opened 40%", 0, HeuristicScorer.score(n(null), s(shown = 10, clicked = 4))),
            Triple("swiped 80%, 10 samples", -30, HeuristicScorer.score(n(null), s(shown = 10, swiped = 8))),
            Triple("swiped 100%, 9 samples", 0, HeuristicScorer.score(n(null), s(shown = 9, swiped = 9))),
            Triple("swiped 70%", 0, HeuristicScorer.score(n(null), s(shown = 10, swiped = 7))),
            Triple("11 in 24 h", -15, HeuristicScorer.score(n(null), s(window = 11))),
            Triple("10 in 24 h", 0, HeuristicScorer.score(n(null), s(window = 10))),
            Triple("restored before", 25, HeuristicScorer.score(n(null), s(restored = 1))),
            Triple("promo, swiped, busy", -85, HeuristicScorer.score(n("promo"), s(shown = 20, swiped = 20, window = 30))),
            Triple("contact msg, opened, restored", 95, HeuristicScorer.score(n("msg", true), s(shown = 4, clicked = 4, restored = 2))),
        )
        for ((name, want, got) in rows) assertEquals(name, want, got)
    }
}
