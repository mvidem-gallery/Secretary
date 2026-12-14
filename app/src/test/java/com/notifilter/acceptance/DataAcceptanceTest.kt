package com.notifilter.acceptance

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.notifilter.anonymize.ContactNameSource
import com.notifilter.anonymize.LayeredAnonymizer
import com.notifilter.anonymize.SensitiveApps
import com.notifilter.classify.Action
import com.notifilter.classify.KeywordLists
import com.notifilter.classify.NotificationInput
import com.notifilter.classify.QuietHours
import com.notifilter.classify.RuleClassifier
import com.notifilter.classify.RuleSettings
import com.notifilter.data.NotiFilterDatabase
import com.notifilter.data.repo.AppSettingsRepository
import com.notifilter.data.repo.JournalRepository
import com.notifilter.data.repo.RestoreResult
import com.notifilter.dataset.DatasetExporter
import com.notifilter.dataset.DatasetRepository
import com.notifilter.dataset.ExportOptions
import com.notifilter.dataset.LabelingRepository
import com.notifilter.dataset.MilestoneChecker
import com.notifilter.dataset.MutableClock
import com.notifilter.dataset.anon
import com.notifilter.dataset.decision
import com.notifilter.dataset.inMemoryDb
import com.notifilter.dataset.notification
import com.notifilter.notify.AndroidDatasetNotifier
import com.notifilter.notify.AndroidRestoredNotifier
import com.notifilter.notify.NotificationChannels
import com.notifilter.pipeline.FakeCounters
import com.notifilter.pipeline.FilterPipeline
import com.notifilter.pipeline.NotificationActuator
import com.notifilter.pipeline.PipelineOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant

/** Spec 15, criteria 2 to 5, on a real Room database, real DataStore and the real Android notifiers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DataAcceptanceTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val keywords = KeywordLists.parse(File("src/main/res/raw/default_keywords.json").readText(Charsets.UTF_8))
    private val clock = MutableClock(Instant.parse("2026-12-07T12:00:00Z").toEpochMilli())
    private val sensitive = SensitiveApps(setOf("com.bank"))
    private var settings = RuleSettings(keywords.green, keywords.red)
    private val removed = mutableListOf<String>()
    private lateinit var db: NotiFilterDatabase

    private val actuator = object : NotificationActuator {
        override fun cancel(key: String) { removed += key }
        override fun snooze(key: String, durationMs: Long) { removed += key }
    }

    private val contacts = object : ContactNameSource {
        override fun names() = listOf("Олена Тестенко")
    }

    @Before fun setUp() {
        db = inMemoryDb()
    }

    @After fun tearDown() {
        db.close()
    }

    private fun repository(database: NotiFilterDatabase = db) = DatasetRepository(database.datasetDao(), sensitive)

    private fun pipeline() = FilterPipeline(
        LayeredAnonymizer(contacts),
        RuleClassifier({ settings }, db.appStatsDao(), clock),
        { settings }, db.journalDao(), db.appStatsDao(), repository(), clock, FakeCounters(), context.packageName,
    )

    private fun n(
        key: String, text: String, title: String = "Shop", pkg: String = "com.shop",
        category: String? = null, channel: String? = null,
    ) = NotificationInput(key, pkg, "Shop", title, text, category, channel, 1_000L, false)

    private fun posted(): List<Notification> =
        shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    // ---- 2: every removed notification is journaled with a reason and can be restored ----

    @Test fun `each removed or snoozed notification is journaled with a reason and can be restored`() = runBlocking {
        val journal = JournalRepository(
            db.journalDao(), repository(), db.appStatsDao(), db.appRuleDao(), AndroidRestoredNotifier(context), clock,
        )
        val originals = listOf(
            n("a", "Знижки до 50%", category = "promo"),
            n("b", "Новинки", channel = "marketing"),
            n("c", "Знижки до 50%", category = "promo"), // a duplicate text is journaled again
        )
        val p = pipeline()
        for (i in originals) p.process(i, actuator)
        settings = settings.copy(quietHours = QuietHours(true, 0, 23 * 60))
        val night = n("d", "Нічне повідомлення")
        assertEquals(PipelineOutcome.SNOOZED, p.process(night, actuator))

        val rows = journal.observe().first().sortedBy { it.id }
        assertEquals(removed, rows.map { it.notificationKey })
        assertTrue(rows.all { it.reason.isNotBlank() })
        assertEquals((originals + night).map { it.text }, rows.map { it.text })

        for (row in rows) assertEquals(RestoreResult.RESTORED, journal.restore(row.id))
        val restored = posted()
        assertEquals(rows.size, restored.size)
        assertTrue(restored.all { it.channelId == NotificationChannels.RESTORED })
        assertEquals(
            rows.map { it.text }.sorted(),
            restored.map { it.extras.getCharSequence(Notification.EXTRA_TEXT).toString() }.sorted(),
        )
        assertTrue(db.datasetDao().getAll().all { it.manualLabel == 1 })

        // The restored copy is our own notification, so it is not filtered away again.
        val copy = n("copy", "Знижки до 50%", pkg = context.packageName, channel = NotificationChannels.RESTORED)
        assertEquals(PipelineOutcome.SKIPPED, p.process(copy, actuator))
    }

    // ---- 3: dataset records are anonymized and duplicates are not counted ----

    private val secrets = listOf("380501234567", "050 123 45 67", "user@example.com", "UA213223130000026007233566001",
        "4111 1111 1111 1111", "1 299,00", "482913", "https://example.com/x", "Олен", "Тестенко")

    @Test fun `no personal value reaches any column of the dataset`() = runBlocking {
        val p = pipeline()
        p.process(
            n("1", "Привіт від Олени: дзвони 050 123 45 67 або пиши user@example.com", title = "Олена Тестенко",
                pkg = "com.chat", category = "msg", channel = "chat_380501234567@example.com"),
            actuator,
        )
        p.process(n("2", "Переказ 1 299,00 грн на UA213223130000026007233566001, картка 4111 1111 1111 1111"), actuator)
        p.process(n("3", "Код 482913, деталі https://example.com/x", channel = "user@example.com"), actuator)

        val rows = db.datasetDao().getAll()
        assertEquals(3, rows.size)
        val stored = rows.joinToString("\n") { listOfNotNull(it.anonTitle, it.anonText, it.channelId, it.category).joinToString("|") }
        for (s in secrets) assertFalse("$s leaked into: $stored", stored.contains(s, ignoreCase = true))
    }

    @Test fun `a channel id stored before the scrub is still not exported`() = runBlocking {
        pipeline().process(n("1", "Новинки"), actuator)
        val old = db.datasetDao().getAll().single()
        db.datasetDao().deleteAll()
        db.datasetDao().insertIgnore(old.copy(channelId = "chat_380501234567@example.com"))
        db.datasetDao().setManualLabel(old.id, 1, 1L)
        assertEquals(null, DatasetExporter(db.datasetDao(), clock).rows().single().channel)
    }

    @Test fun `ordinary channel ids are kept`() = runBlocking {
        pipeline().process(n("1", "Новинки", channel = "Marketing_v2"), actuator)
        assertEquals("marketing_v2", db.datasetDao().getAll().single().channelId)
    }

    @Test fun `texts that differ only in private values count once`() = runBlocking {
        val p = pipeline()
        for ((i, code) in listOf("111111", "222222", "333333").withIndex()) {
            p.process(n("k$i", "Ваш код: $code"), actuator)
        }
        assertEquals(1, db.datasetDao().observeUniqueCount().first())
        assertEquals(3, db.datasetDao().getAll().single().duplicates)
    }

    // ---- 4: the 1000th unique record notifies once and leads to labeling ----

    private suspend fun add(repo: DatasetRepository, text: String) {
        val input = notification(key = text, text = text)
        repo.record(input, anon(input), decision(Action.KEEP), emptySet())
    }

    @Test fun `the 1000th unique record notifies once, with an intent to the labeling screen`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "m.preferences_pb") }
            val appSettings = AppSettingsRepository(store)
            val repo = repository()
            fun checker() = MilestoneChecker(db.datasetDao(), appSettings, AndroidDatasetNotifier(context))

            val watching = scope.launch { checker().watch() }
            repeat(999) { add(repo, "record $it") }
            repeat(5) { add(repo, "record 0") } // duplicates do not count towards 1000
            delay(500)
            assertTrue(posted().isEmpty())

            add(repo, "record 999")
            withTimeout(10_000) { while (posted().isEmpty()) delay(20) }
            withTimeout(10_000) { while (!appSettings.isMilestoneNotified()) delay(20) }
            val milestone = posted().single()
            assertEquals(NotificationChannels.DATASET, milestone.channelId)
            watching.cancelAndJoin()

            val intent: Intent = shadowOf(milestone.contentIntent).savedIntent
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals(com.notifilter.ui.LABELING_DEEP_LINK, intent.dataString)
            assertEquals(
                "com.notifilter.MainActivity",
                context.packageManager.resolveActivity(intent, 0)?.activityInfo?.name,
            )
            val start = milestone.actions.single { it.title == "Почати розмітку" }
            assertEquals(intent.dataString, shadowOf(start.actionIntent).savedIntent.dataString)

            // Dismissed, more records, and a new process: nothing is posted again.
            context.getSystemService(NotificationManager::class.java).cancelAll()
            add(repo, "record 1000")
            assertFalse(checker().onUniqueCount(db.datasetDao().count()))
            assertTrue(posted().isEmpty())
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    // ---- 5: labeling survives interruption; the export is the contract's DatasetRow ----

    private fun fileDb() = Room.databaseBuilder(context, NotiFilterDatabase::class.java, "acceptance.db")
        .allowMainThreadQueries().build()

    @Test fun `labels survive a restart in the middle of labeling`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "l.preferences_pb") }
        fun labeling(database: NotiFilterDatabase) =
            LabelingRepository(database.datasetDao(), repository(database), AppSettingsRepository(store), clock)

        val first = fileDb()
        val done = mutableListOf<String>()
        try {
            repeat(5) { add(repository(first), "item $it") }
            val session = labeling(first)
            repeat(2) { round ->
                val card = session.observe().first().current!!
                assertTrue(session.label(card.id, important = round == 0))
                done += card.id
            }
        } finally {
            first.close()
        }

        val second = fileDb()
        try {
            val state = labeling(second).observe().first()
            assertEquals(2, state.labeled)
            assertEquals(1, state.important)
            assertEquals(1, state.noise)
            assertEquals(3, state.remaining)
            assertFalse(state.current!!.id in done)
            val exported = DatasetExporter(second.datasetDao(), clock).rows()
            assertEquals(done.toSet(), exported.map { it.id }.toSet())
        } finally {
            second.close()
            scope.cancel()
        }
    }

    /** The `DatasetRow` block of the shared contract: required names and each property's declared type. */
    private fun contractRow(): Pair<Set<String>, Map<String, String>> {
        val lines = File("../.agents/contracts/openapi.yaml").readLines()
        val block = lines.dropWhile { it != "    DatasetRow:" }.drop(1).takeWhile { it.startsWith("      ") }
        val required = block.dropWhile { it != "      required:" }.drop(1)
            .takeWhile { it.startsWith("        - ") }.map { it.removePrefix("        - ") }.toSet()
        val types = mutableMapOf<String, String>()
        var name = ""
        for (line in block.dropWhile { it != "      properties:" }.drop(1).takeWhile { it.startsWith("        ") }) {
            if (line.startsWith("        ") && !line.startsWith("         ")) name = line.trim().removeSuffix(":")
            if (line.startsWith("          type: ")) types[name] = line.substringAfter("type: ")
        }
        return required to types
    }

    @Test fun `every exported line is a DatasetRow of the shared contract`() = runBlocking {
        val p = pipeline()
        p.process(n("1", "Знижки до 50%", category = "PROMO", channel = "Marketing"), actuator)
        p.process(n("2", "Перший рядок\nдругий \"рядок\""), actuator)
        p.process(n("3", "Доставка прибула"), actuator)
        val unlabeled = db.datasetDao().getAll().first { it.anonText.startsWith("Перший") }
        db.datasetDao().applyRemoval(unlabeled.id, 1, 3, 1, "behavior_click")

        val out = ByteArrayOutputStream()
        val count = DatasetExporter(db.datasetDao(), clock).write(out, ExportOptions(manualOnly = false))
        assertEquals(3, count)
        val text = out.toString("UTF-8")
        assertTrue(text.endsWith("\n"))

        val (required, types) = contractRow()
        assertEquals(14, required.size)
        assertEquals(required, types.keys)
        for (line in text.removeSuffix("\n").split("\n")) {
            val row = Json.parseToJsonElement(line).jsonObject
            assertEquals(required, row.keys)
            for ((name, type) in types) {
                val value = row.getValue(name) as JsonPrimitive
                val ok = when (type) {
                    "string" -> value.isString
                    "integer" -> !value.isString && value.content.toLongOrNull() != null
                    "number" -> !value.isString && value.content.toDoubleOrNull() != null
                    "[string, \"null\"]" -> value is JsonNull || (value.isString && value.content == value.content.lowercase())
                    else -> error("unhandled contract type $type for $name")
                }
                assertTrue("$name=$value is not $type", ok)
            }
            assertTrue(row.getValue("label").jsonPrimitive.content in setOf("0", "1"))
            val weights = mapOf("manual" to 1.0, "rule" to 0.6, "behavior_click" to 0.4, "behavior_swipe" to 0.4)
            assertEquals(
                weights.getValue(row.getValue("label_source").jsonPrimitive.content),
                row.getValue("weight").jsonPrimitive.content.toDouble(), 0.0,
            )
            assertEquals("1", row.getValue("schema_version").jsonPrimitive.content)
        }
    }
}
