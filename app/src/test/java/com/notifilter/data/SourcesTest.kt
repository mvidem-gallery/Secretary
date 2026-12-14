package com.notifilter.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.notifilter.anonymize.SensitiveApps
import com.notifilter.classify.Action
import com.notifilter.classify.KeywordLists
import com.notifilter.classify.KeywordsProvider
import com.notifilter.classify.QuietHours
import com.notifilter.data.repo.JournalRepository
import com.notifilter.data.repo.KeywordGroup
import com.notifilter.data.repo.ProfileApps
import com.notifilter.data.repo.RestoreResult
import com.notifilter.data.repo.RulesProfileApplier
import com.notifilter.data.repo.RulesRepository
import com.notifilter.dataset.DatasetRepository
import com.notifilter.dataset.MutableClock
import com.notifilter.dataset.RoomDatasetProgressSource
import com.notifilter.dataset.anon
import com.notifilter.dataset.decision
import com.notifilter.dataset.inMemoryDb
import com.notifilter.dataset.notification
import com.notifilter.notify.RestoredNotifier
import com.notifilter.ui.state.FilterProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The Backend-side sources the UI screens use: journal, rules, profile, dataset progress. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SourcesTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: NotiFilterDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var store: DataStore<Preferences>
    private lateinit var rules: RulesRepository
    private lateinit var clock: MutableClock
    private lateinit var dataset: DatasetRepository
    private lateinit var journal: JournalRepository
    private val shown = mutableListOf<JournalEntry>()
    private var canShow = true

    private val sensitive = SensitiveApps(setOf("com.bank", "com.sms"))
    private val defaults = KeywordsProvider { KeywordLists(listOf("код", "оплата"), listOf("знижк", "акці")) }
    private val notifier = RestoredNotifier { shown += it; canShow }

    @Before fun setUp() {
        db = inMemoryDb()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        store = PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "settings.preferences_pb") }
        rules = RulesRepository(store, db.appRuleDao(), db.appStatsDao(), defaults)
        clock = MutableClock(50_000L)
        dataset = DatasetRepository(db.datasetDao(), sensitive)
        journal = JournalRepository(db.journalDao(), dataset, db.appStatsDao(), db.appRuleDao(), notifier, clock)
    }

    @After fun tearDown() {
        scope.cancel()
        db.close()
    }

    // ---- rules ----

    @Test fun `defaults come from the keyword file, quiet hours off, cancel on remove`() = runBlocking {
        val s = rules.load()
        assertEquals(listOf("код", "оплата"), s.greenKeywords)
        assertEquals(listOf("знижк", "акці"), s.redKeywords)
        assertFalse(s.quietHours.enabled)
        assertNull(s.removeSnoozeMinutes)
        assertEquals(RulesRepository.DEFAULT_THRESHOLD, rules.observeRemoveThreshold().first(), 0.0001f)
    }

    @Test fun `keywords are added lower-cased, deduplicated and removed`() = runBlocking {
        rules.addKeyword(KeywordGroup.RED, "  РОЗПРОДАЖ ")
        rules.addKeyword(KeywordGroup.RED, "розпродаж")
        rules.addKeyword(KeywordGroup.RED, "   ")
        rules.addKeyword(KeywordGroup.GREEN, "посилка")
        assertEquals(listOf("знижк", "акці", "розпродаж"), rules.load().redKeywords)
        assertEquals(listOf("код", "оплата", "посилка"), rules.load().greenKeywords)
        rules.removeKeyword(KeywordGroup.RED, "Знижк")
        assertEquals(listOf("акці", "розпродаж"), rules.load().redKeywords)
        rules.resetKeywords()
        assertEquals(listOf("знижк", "акці"), rules.load().redKeywords)
    }

    @Test fun `app modes are written to app_rules and show up in settings and the app list`() = runBlocking {
        db.appStatsDao().recordPosted("com.shop", "Shop", 0)
        db.appStatsDao().recordPosted("com.chat", "Chat", 0)
        assertEquals(listOf(AppMode.AUTO, AppMode.AUTO), rules.observeApps().first().map { it.mode })
        rules.setAppMode("com.shop", AppMode.REMOVE)
        rules.setAppMode("com.ruleonly", AppMode.ALWAYS)
        assertEquals(AppMode.REMOVE, rules.load().appModes["com.shop"])
        val apps = rules.observeApps().first()
        assertEquals(listOf("Chat", "com.ruleonly", "Shop"), apps.map { it.appLabel })
        assertEquals(AppMode.AUTO, apps.first { it.packageName == "com.chat" }.mode)
    }

    @Test fun `important contacts, quiet hours, remove action and threshold persist`() = runBlocking {
        rules.addImportantContact("  Мама ")
        rules.addImportantContact("мама")
        assertEquals(setOf("мама"), rules.load().importantContacts)
        rules.removeImportantContact("МАМА")
        assertTrue(rules.load().importantContacts.isEmpty())

        rules.setQuietHours(QuietHours(true, 23 * 60, 6 * 60 + 30))
        assertEquals(QuietHours(true, 1380, 390), rules.load().quietHours)
        rules.setQuietHours(QuietHours(true, -5, 99_999))
        assertEquals(QuietHours(true, 0, 1439), rules.load().quietHours)

        rules.setRemoveSnoozeMinutes(30)
        assertEquals(30, rules.load().removeSnoozeMinutes)
        rules.setRemoveSnoozeMinutes(null)
        assertNull(rules.load().removeSnoozeMinutes)

        rules.setRemoveThreshold(0.99f)
        assertEquals(0.95f, rules.observeRemoveThreshold().first(), 0.0001f)
        rules.setRemoveThreshold(0.1f)
        assertEquals(0.70f, rules.observeRemoveThreshold().first(), 0.0001f)
    }

    // ---- onboarding profile ----

    private val profileApps = ProfileApps(messengers = listOf("org.telegram.messenger"), noisy = listOf("com.instagram.android"))

    private fun applier() = RulesProfileApplier(db.appRuleDao(), db.appStatsDao(), rules, { profileApps }, sensitive)

    @Test fun `balanced sets messengers to always and the default threshold`() = runBlocking {
        applier().apply(FilterProfile.BALANCED)
        assertEquals(mapOf("org.telegram.messenger" to AppMode.ALWAYS), rules.load().appModes)
        assertEquals(0.85f, rules.observeRemoveThreshold().first(), 0.0001f)
    }

    @Test fun `minimal noise removes the noisy list and lowers the threshold`() = runBlocking {
        applier().apply(FilterProfile.MINIMAL_NOISE)
        val modes = rules.load().appModes
        assertEquals(AppMode.REMOVE, modes["com.instagram.android"])
        assertEquals(AppMode.ALWAYS, modes["org.telegram.messenger"])
        assertEquals(0.75f, rules.observeRemoveThreshold().first(), 0.0001f)
    }

    @Test fun `messengers only removes every seen app except messengers and sensitive apps`() = runBlocking {
        db.appStatsDao().recordPosted("com.game", "Game", 0)
        db.appStatsDao().recordPosted("org.telegram.messenger", "Telegram", 0)
        db.appStatsDao().recordPosted("com.bank", "Bank", 0)
        applier().apply(FilterProfile.MESSENGERS_ONLY)
        val modes = rules.load().appModes
        assertEquals(AppMode.REMOVE, modes["com.game"])
        assertEquals(AppMode.ALWAYS, modes["org.telegram.messenger"])
        assertEquals(AppMode.ALWAYS, modes["com.bank"]) // a code or a call is never lost
        assertEquals(AppMode.ALWAYS, modes["com.sms"])
        assertEquals(AppMode.REMOVE, modes["com.instagram.android"])
        assertEquals(0.70f, rules.observeRemoveThreshold().first(), 0.0001f)
    }

    @Test fun `profile leaves other apps' modes alone`() = runBlocking {
        rules.setAppMode("com.mine", AppMode.ALWAYS)
        applier().apply(FilterProfile.MINIMAL_NOISE)
        assertEquals(AppMode.ALWAYS, rules.load().appModes["com.mine"])
    }

    @Test fun `bundled profile file parses`() {
        val text = File("src/main/res/raw/profile_apps.json").readText()
        val apps = ProfileApps.parse(text)
        assertTrue("org.telegram.messenger" in apps.messengers)
        assertTrue(apps.noisy.isNotEmpty())
    }

    // ---- journal ----

    private suspend fun journaled(
        text: String = "Знижка",
        pkg: String = "com.shop",
        label: String = "Shop",
        withDataset: Boolean = true,
        at: Long = 1_000L,
    ): Long {
        val n = notification(key = "k$text", pkg = pkg, title = "T-$text", text = text, postedAt = at)
        val id = if (withDataset) dataset.record(n, anon(n), decision(Action.REMOVE), emptySet()) else null
        return db.journalDao().insert(
            JournalEntry(
                notificationKey = n.key, packageName = pkg, appLabel = label, title = n.title, text = text,
                category = null, channelId = null, postedAt = at, action = Action.REMOVE, reason = "Слово «знижк»",
                source = com.notifilter.classify.DecisionSource.RULE, pImportant = null, createdAt = at, datasetId = id,
            ),
        )
    }

    @Test fun `journal filters by app and by text in title, text, label and reason`() = runBlocking {
        journaled("Знижка", "com.shop", "Shop")
        journaled("Привіт", "com.chat", "Chat")
        assertEquals(2, journal.observe().first().size)
        assertEquals(listOf("Chat"), journal.observe(packageName = "com.chat").first().map { it.appLabel })
        assertEquals(listOf("Shop"), journal.observe(query = " ЗНИЖКА ").first().map { it.appLabel }.take(1))
        assertEquals(2, journal.observe(query = "знижк").first().size) // matches the reason of both
        assertEquals(1, journal.observe(query = "t-привіт").first().size)
        assertEquals(listOf("Chat", "Shop"), journal.observeApps().first().map { it.appLabel })
    }

    @Test fun `restore posts the notification, labels important and counts restored`() = runBlocking {
        val id = journaled()
        assertEquals(RestoreResult.RESTORED, journal.restore(id))
        assertEquals("Знижка", shown.single().text)
        val row = db.datasetDao().getByHash(DatasetRepository.dedupHash("com.shop", "T-Знижка", "Знижка"))!!
        assertEquals(1, row.manualLabel)
        assertEquals(50_000L, row.labeledAt)
        assertEquals(1, db.appStatsDao().get("com.shop")!!.restored)
    }

    @Test fun `restore without notification permission still labels and counts`() = runBlocking {
        canShow = false
        val id = journaled()
        assertEquals(RestoreResult.NOT_SHOWN, journal.restore(id))
        assertEquals(1, db.datasetDao().observeManualCount().first())
        assertEquals(1, db.appStatsDao().get("com.shop")!!.restored)
    }

    @Test fun `restore of an unknown entry changes nothing`() = runBlocking {
        assertEquals(RestoreResult.NOT_FOUND, journal.restore(999))
        assertTrue(shown.isEmpty())
    }

    @Test fun `noise and important labels set manualLabel, the last one wins`() = runBlocking {
        val id = journaled()
        assertTrue(journal.markNoise(id))
        val hash = DatasetRepository.dedupHash("com.shop", "T-Знижка", "Знижка")
        assertEquals(0, db.datasetDao().getByHash(hash)!!.manualLabel)
        assertTrue(journal.markImportant(id))
        assertEquals(1, db.datasetDao().getByHash(hash)!!.manualLabel)
        assertTrue(shown.isEmpty()) // labelling does not re-post
    }

    @Test fun `labels need a linked dataset record`() = runBlocking {
        val id = journaled(withDataset = false)
        assertFalse(journal.markNoise(id))
        assertFalse(journal.markImportant(999))
    }

    @Test fun `always keep sets the app mode`() = runBlocking {
        journal.alwaysKeep("com.shop")
        assertEquals(AppMode.ALWAYS, rules.load().appModes["com.shop"])
    }

    // ---- dataset progress ----

    @Test fun `progress counts unique records only and flags labeled at the target`() = runBlocking {
        val source = RoomDatasetProgressSource(db.datasetDao())
        for (i in 1..3) {
            val n = notification(key = "k$i", text = "text ${i % 2}") // two distinct texts, one repeated
            dataset.record(n, anon(n), decision(Action.KEEP), emptySet())
        }
        val p = source.observe().first()
        assertEquals(2, p.uniqueCount)
        assertEquals(1000, p.target)
        assertFalse(p.ready)
        assertFalse(p.labeled)
    }

    @Test fun `progress is ready at 1000 unique records and labeled at 1000 manual labels`() = runBlocking {
        val source = RoomDatasetProgressSource(db.datasetDao())
        for (i in 1..1000) {
            val n = notification(key = "k$i", text = "text $i")
            val id = dataset.record(n, anon(n), decision(Action.KEEP), emptySet())
            if (i <= 999) dataset.setManualLabel(id, true, 1L)
        }
        assertTrue(source.observe().first().ready)
        assertFalse(source.observe().first().labeled)
        val n = notification(key = "k1001", text = "text 1001")
        dataset.setManualLabel(dataset.record(n, anon(n), decision(Action.KEEP), emptySet()), false, 1L)
        assertTrue(source.observe().first().labeled)
    }
}
