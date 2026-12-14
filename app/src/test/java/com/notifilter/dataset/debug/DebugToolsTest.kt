package com.notifilter.dataset.debug

import com.notifilter.data.DatasetRecord
import com.notifilter.dataset.FakeDatasetDao
import com.notifilter.dataset.FakeSettings
import com.notifilter.dataset.MilestoneChecker
import com.notifilter.dataset.MutableClock
import com.notifilter.notify.DatasetNotifier
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugToolsTest {
    private val dao = FakeDatasetDao()
    private val settings = FakeSettings()
    private val posted = mutableListOf<Pair<DebugNotificationSpec, Int>>()
    private val poster = DebugNotificationPoster { spec, id -> posted += spec to id; true }

    private fun tools(debug: Boolean = true) =
        DebugToolsRepository(dao, settings, poster, MutableClock(1_000_000L), debug)

    private fun real(i: Int) = DatasetRecord(
        id = "real-$i", dedupHash = "h$i", packageName = "com.shop", appLabel = "Shop", category = null, channelId = null,
        anonTitle = "t$i", anonText = "x$i", postedAt = i.toLong(), ruleDecision = "KEEP", ruleReason = "r",
        sensitive = false, unsafe = false,
    )

    @Test fun `ten different kinds are posted with distinct ids and fake packages`() = runTest {
        assertEquals(10, tools().postTestNotifications())
        assertEquals(DebugKind.entries.toSet(), posted.map { it.first.kind }.toSet())
        assertEquals(10, posted.map { it.second }.toSet().size)
        assertTrue(posted.all { it.first.packageName.startsWith(DebugIdentity.FAKE_PREFIX) })
    }

    @Test fun `release build posts nothing and changes nothing`() = runTest {
        val t = tools(debug = false)
        assertFalse(t.available)
        assertEquals(0, t.postTestNotifications())
        assertEquals(CounterStatus.UNAVAILABLE, t.setCounterBelowTarget().status)
        assertEquals(0, t.removeSyntheticRows())
        assertTrue(posted.isEmpty() && dao.rows.isEmpty())
    }

    @Test fun `counter 999 adds marked rows and re-arms the milestone notification`() = runTest {
        repeat(3) { dao.insertIgnore(real(it)) }
        settings.milestone = true
        val r = tools().setCounterBelowTarget()
        assertEquals(CounterResult(CounterStatus.DONE, realRows = 3, added = 996, total = 999), r)
        assertEquals(999, dao.rows.size)
        assertEquals(996, dao.rows.count { it.id.startsWith(DebugIdentity.SYNTHETIC_ID_PREFIX) })
        assertFalse(settings.milestone)
        assertTrue(dao.rows.filter { it.id.startsWith("debug-") }.all {
            !it.sensitive && !it.unsafe && it.weakLabel == null && it.manualLabel == null && it.synced
        })
    }

    @Test fun `running it twice does not stack synthetic rows`() = runTest {
        val t = tools()
        t.setCounterBelowTarget()
        t.setCounterBelowTarget()
        assertEquals(999, dao.rows.size)
    }

    @Test fun `the next unique notification fires the milestone notification`() = runTest {
        tools().setCounterBelowTarget()
        var shown = 0
        val notifier = object : DatasetNotifier {
            override fun showMilestone(): Boolean { shown++; return true }
            override fun showLabelingReminder() = true
        }
        val checker = MilestoneChecker(dao, settings, notifier)
        assertFalse(checker.onUniqueCount(dao.count()))
        dao.insertIgnore(real(5000))
        assertTrue(checker.onUniqueCount(dao.count()))
        assertEquals(1, shown)
        assertTrue(settings.milestone)
    }

    @Test fun `removing synthetic rows keeps real ones`() = runTest {
        dao.insertIgnore(real(1))
        val t = tools()
        t.setCounterBelowTarget()
        assertEquals(998, t.removeSyntheticRows())
        assertEquals(listOf("real-1"), dao.rows.map { it.id })
    }

    @Test fun `with 999 or more real rows nothing is added`() = runTest {
        repeat(1000) { dao.insertIgnore(real(it)) }
        val r = tools().setCounterBelowTarget()
        assertEquals(CounterStatus.TOO_MANY_REAL_ROWS, r.status)
        assertEquals(1000, dao.rows.size)
    }

    @Test fun `fake identity is accepted only for our debug channel in a debug build`() {
        fun resolve(
            own: String = "com.notifilter", pkg: String = "com.notifilter", channel: String? = "debug",
            fake: String? = "debug.sms", label: String? = "SMS", debug: Boolean = true,
        ) = DebugIdentity.resolve(own, pkg, channel, fake, label, debug)
        assertEquals(DebugIdentity.Identity("debug.sms", "SMS"), resolve())
        assertEquals("debug.sms", resolve(label = " ")?.appLabel)
        assertNull(resolve(debug = false))
        assertNull(resolve(pkg = "com.other"))
        assertNull(resolve(channel = "dataset"))
        assertNull(resolve(channel = null))
        assertNull(resolve(fake = "com.bank"))
        assertNull(resolve(fake = "debug."))
        assertNull(resolve(fake = null))
        assertNotNull(resolve())
    }
}
