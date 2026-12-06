package com.notifilter.dataset

import com.notifilter.anonymize.SensitiveApps
import com.notifilter.classify.Action
import com.notifilter.data.AppStats
import com.notifilter.data.NotiFilterDatabase
import com.notifilter.data.recordPosted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Dedup (7.1), weak labels (7.2) and app_stats updates against a real in-memory Room database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DatasetFlowTest {
    private lateinit var db: NotiFilterDatabase
    private lateinit var clock: MutableClock
    private lateinit var repo: DatasetRepository
    private lateinit var removal: RemovalHandler

    @Before fun setUp() {
        db = inMemoryDb()
        clock = MutableClock(1_000L)
        repo = DatasetRepository(db.datasetDao(), SensitiveApps(setOf("com.bank")))
        removal = RemovalHandler(db.datasetDao(), db.appStatsDao(), clock)
    }

    @After fun tearDown() = db.close()

    private suspend fun record(
        n: com.notifilter.classify.NotificationInput,
        action: Action = Action.KEEP,
        confident: Boolean = true,
        unsafe: Boolean = false,
        always: Set<String> = emptySet(),
    ) = repo.record(n, anon(n, unsafe), decision(action, confident), always)

    // ---- dedup ----

    @Test fun `same package title and text counts as a duplicate not a new row`() = runTest {
        val a = record(notification(key = "k1"))
        val b = record(notification(key = "k2", postedAt = 5_000L))
        assertEquals(a, b)
        val rows = db.datasetDao().observeUniqueCount().first()
        assertEquals(1, rows)
        val row = db.datasetDao().getById(a)!!
        assertEquals(2, row.duplicates)
        assertEquals("k2", row.notificationKey)
        assertEquals(1_000L, row.postedAt)
        assertEquals(5_000L, row.lastPostedAt)
    }

    @Test fun `different text or package is a new row`() = runTest {
        record(notification())
        record(notification(text = "Other"))
        record(notification(pkg = "com.other"))
        assertEquals(3, db.datasetDao().observeUniqueCount().first())
    }

    @Test fun `hash separates title and text so shifted boundaries differ`() {
        assertTrue(
            DatasetRepository.dedupHash("p", "ab", "c") != DatasetRepository.dedupHash("p", "a", "bc"),
        )
        assertEquals(64, DatasetRepository.dedupHash("p", "t", "x").length)
    }

    @Test fun `anonymized fields and flags are stored, category and channel lower-cased`() = runTest {
        val n = notification(pkg = "com.bank", category = "PROMO", channel = "Marketing")
        val id = record(n, Action.REMOVE, unsafe = true)
        val row = db.datasetDao().getById(id)!!
        assertEquals("promo", row.category)
        assertEquals("marketing", row.channelId)
        assertTrue(row.unsafe)
        assertTrue(row.sensitive) // listed bank package
        assertEquals("REMOVE", row.ruleDecision)
        assertEquals("reason", row.ruleReason)
    }

    @Test fun `apps in Always mode are sensitive`() = runTest {
        val id = record(notification(), always = setOf("com.shop"))
        assertTrue(db.datasetDao().getById(id)!!.sensitive)
        val other = record(notification(text = "x"))
        assertFalse(db.datasetDao().getById(other)!!.sensitive)
    }

    // ---- rule weak labels ----

    @Test fun `confident keep is label 1 rule, confident remove is label 0 rule`() = runTest {
        val keep = db.datasetDao().getById(record(notification(text = "a")))!!
        val remove = db.datasetDao().getById(record(notification(text = "b"), Action.REMOVE))!!
        assertEquals(1 to "rule", keep.weakLabel to keep.weakLabelSource)
        assertEquals(0 to "rule", remove.weakLabel to remove.weakLabelSource)
    }

    @Test fun `unsure and snooze decisions get no weak label`() = runTest {
        val unsure = db.datasetDao().getById(record(notification(text = "a"), Action.REMOVE, confident = false))!!
        val snooze = db.datasetDao().getById(record(notification(text = "b"), Action.SNOOZE))!!
        assertNull(unsure.weakLabel)
        assertNull(snooze.weakLabel)
    }

    // ---- behaviour weak labels ----

    @Test fun `click gives label 1 behavior_click and counts clicked`() = runTest {
        val id = record(notification(), confident = false)
        clock.now = 30_000L
        removal.onRemoved("k1", RemovalReason.CLICK)
        val row = db.datasetDao().getById(id)!!
        assertEquals(1, row.weakLabel)
        assertEquals("behavior_click", row.weakLabelSource)
        assertEquals(RemovalReason.CLICK, row.removalReason)
        assertEquals(29L, row.shownSeconds)
        assertNull(row.notificationKey)
        assertEquals(1, db.appStatsDao().get("com.shop")!!.clicked)
    }

    @Test fun `swipe under 10 seconds gives label 0 behavior_swipe`() = runTest {
        val id = record(notification(), confident = false)
        clock.now = 1_000L + 9_000L
        removal.onRemoved("k1", RemovalReason.CANCEL)
        val row = db.datasetDao().getById(id)!!
        assertEquals(0, row.weakLabel)
        assertEquals("behavior_swipe", row.weakLabelSource)
        assertEquals(1, db.appStatsDao().get("com.shop")!!.swiped)
    }

    @Test fun `swipe after 10 seconds gives no label but still counts as swiped`() = runTest {
        val id = record(notification(), confident = false)
        clock.now = 1_000L + 10_000L
        removal.onRemoved("k1", RemovalReason.CANCEL)
        val row = db.datasetDao().getById(id)!!
        assertNull(row.weakLabel)
        assertEquals(10L, row.shownSeconds)
        assertEquals(1, db.appStatsDao().get("com.shop")!!.swiped)
    }

    @Test fun `our own removal and timeout store the reason only`() = runTest {
        val own = record(notification(key = "own", text = "a"))
        val timeout = record(notification(key = "to", text = "b"), confident = false)
        clock.now = 2_000L
        removal.onRemoved("own", RemovalReason.LISTENER_CANCEL)
        removal.onRemoved("to", RemovalReason.TIMEOUT)
        assertEquals(RemovalReason.LISTENER_CANCEL, db.datasetDao().getById(own)!!.removalReason)
        assertEquals(RemovalReason.TIMEOUT, db.datasetDao().getById(timeout)!!.removalReason)
        assertNull(db.datasetDao().getById(timeout)!!.weakLabel)
        assertNull(db.appStatsDao().get("com.shop"))
    }

    @Test fun `clear all is not a swipe`() = runTest {
        val id = record(notification(), confident = false)
        clock.now = 2_000L
        removal.onRemoved("k1", RemovalReason.CANCEL_ALL)
        assertNull(db.datasetDao().getById(id)!!.weakLabel)
        assertNull(db.appStatsDao().get("com.shop"))
    }

    @Test fun `behaviour never replaces a rule label`() = runTest {
        val id = record(notification(), Action.KEEP) // rule label 1
        clock.now = 2_000L
        removal.onRemoved("k1", RemovalReason.CANCEL)
        val row = db.datasetDao().getById(id)!!
        assertEquals(1, row.weakLabel)
        assertEquals("rule", row.weakLabelSource)
        assertEquals(1, db.appStatsDao().get("com.shop")!!.swiped) // the stat still counts
    }

    @Test fun `a later behaviour label replaces an earlier behaviour label`() = runTest {
        val id = record(notification(key = "k1"), confident = false)
        clock.now = 2_000L
        removal.onRemoved("k1", RemovalReason.CANCEL)
        record(notification(key = "k2", postedAt = 3_000L), confident = false)
        clock.now = 9_000L
        removal.onRemoved("k2", RemovalReason.CLICK)
        val row = db.datasetDao().getById(id)!!
        assertEquals(1, row.weakLabel)
        assertEquals("behavior_click", row.weakLabelSource)
        assertEquals(2, row.duplicates)
    }

    @Test fun `unknown key is ignored`() = runTest {
        removal.onRemoved("nope", RemovalReason.CLICK)
        assertEquals(0, db.datasetDao().observeUniqueCount().first())
    }

    @Test fun `stats feed the heuristic counters`() = runTest {
        db.appStatsDao().recordPosted("com.shop", "Shop", 0L)
        record(notification(key = "a", text = "1"), confident = false)
        record(notification(key = "b", text = "2"), confident = false)
        clock.now = 2_000L
        removal.onRemoved("a", RemovalReason.CLICK)
        removal.onRemoved("b", RemovalReason.CANCEL)
        val stats: AppStats = db.appStatsDao().get("com.shop")!!
        assertEquals(1, stats.shown)
        assertEquals(1, stats.clicked)
        assertEquals(1, stats.swiped)
    }

    // ---- label resolution ----

    @Test fun `manual beats rule beats behaviour with the contract weights`() = runTest {
        val id = record(notification(), Action.REMOVE) // rule 0
        var row = db.datasetDao().getById(id)!!
        assertEquals(ResolvedLabel(0, "rule", 0.6), LabelResolver.resolve(row))
        repo.setManualLabel(id, important = true, now = 7_000L)
        row = db.datasetDao().getById(id)!!
        assertEquals(ResolvedLabel(1, "manual", 1.0), LabelResolver.resolve(row))
        assertEquals(7_000L, row.labeledAt)

        val b = db.datasetDao().getById(record(notification(text = "z"), confident = false))!!
        assertNull(LabelResolver.resolve(b))
        assertEquals(ResolvedLabel(1, "behavior_click", 0.4), LabelResolver.resolve(b.copy(weakLabel = 1, weakLabelSource = "behavior_click")))
    }

    @Test fun `manual label on a missing record returns false`() = runTest {
        assertFalse(repo.setManualLabel("missing", true, 1L))
    }
}
