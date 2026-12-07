package com.notifilter.data.remote

import com.notifilter.data.DatasetRecord
import com.notifilter.data.log.AppLog
import com.notifilter.dataset.FakeDatasetDao
import com.notifilter.dataset.MutableClock
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

class ServerWorkTest {
    @get:Rule val tmp = TemporaryFolder()

    private val api = FakeServerApi()
    private val source = FakeApiSource(api)
    private val clock = MutableClock(1_000L)

    private fun record(
        id: String,
        sensitive: Boolean = false,
        unsafe: Boolean = false,
        manual: Int? = null,
        weak: Int? = null,
        weakSource: String? = null,
        synced: Boolean = false,
        postedAt: Long = 10L,
    ) = DatasetRecord(
        id = id, dedupHash = "h$id", packageName = "com.shop", appLabel = "Shop", category = "promo", channelId = null,
        anonTitle = "T", anonText = "X", postedAt = postedAt, ruleDecision = "REMOVE", ruleReason = "r",
        weakLabel = weak, weakLabelSource = weakSource, manualLabel = manual,
        sensitive = sensitive, unsafe = unsafe, synced = synced,
    )

    // ---- checkConnection ----

    @Test fun `checkConnection stores a verified trained server`() = runTest {
        val settings = testSettings(tmp.root, fakeAllowed = false)
        settings.setServerUrl("https://example.test")
        settings.setToken("t")
        val r = ServerRepository(source, settings, clock).checkConnection()
        assertEquals(ConnectionResult.Ok("1.0.0", FakeServerApi.trainedModel), r)
        assertEquals(1, api.healthCalls)
        assertEquals(1, api.modelCalls)
        val s = settings.current()
        assertTrue(s.status.connectionVerified)
        assertTrue(s.canEnable)
        assertEquals(1_000L, s.status.checkedAt)
    }

    @Test fun `checkConnection with nothing configured builds no client`() = runTest {
        val settings = testSettings(tmp.root, fakeAllowed = false)
        val real = ServerClientFactory(settings)
        assertEquals(ConnectionResult.NotConfigured, ServerRepository(real, settings, clock).checkConnection())
        settings.setServerUrl("https://example.test")
        assertEquals(ConnectionResult.NotConfigured, ServerRepository(real, settings, clock).checkConnection())
    }

    @Test fun `401 is reported as wrong token and not verified`() = runTest {
        val settings = testSettings(tmp.root, fakeAllowed = false)
        api.health = { throw HttpException(Response.error<Any>(401, "".toResponseBody())) }
        assertEquals(ConnectionResult.Unauthorized, ServerRepository(source, settings, clock).checkConnection())
        assertFalse(settings.current().status.connectionVerified)
        assertEquals(0, api.modelCalls)
    }

    @Test fun `network failure and a wrong health status are failures`() = runTest {
        val settings = testSettings(tmp.root, fakeAllowed = false)
        val repo = ServerRepository(source, settings, clock)
        api.health = { throw IOException("offline") }
        assertEquals(ConnectionResult.Failed, repo.checkConnection())
        api.health = { HealthResponse("starting", "1") }
        assertEquals(ConnectionResult.Failed, repo.checkConnection())
        assertFalse(settings.current().status.connectionVerified)
    }

    @Test fun `model failure after a good health keeps the connection verified but not trained`() = runTest {
        val settings = testSettings(tmp.root, fakeAllowed = false)
        api.model = { throw IOException("x") }
        assertEquals(ConnectionResult.Failed, ServerRepository(source, settings, clock).checkConnection())
        val s = settings.current()
        assertTrue(s.status.connectionVerified)
        assertFalse(s.canEnable)
    }

    @Test fun `an untrained model leaves the switch unavailable`() = runTest {
        val settings = testSettings(tmp.root, fakeAllowed = false)
        api.model = { ModelStatus(false, null, null, 0.15) }
        ServerRepository(source, settings, clock).checkConnection()
        assertFalse(settings.current().canEnable)
    }

    @Test fun `model status refresh needs the server on`() = runTest {
        val settings = testSettings(tmp.root, fakeAllowed = false)
        val repo = ServerRepository(FakeOffApiSource(), settings, clock)
        assertEquals(WorkOutcome.SKIPPED, repo.refreshModelStatus())
        settings.enableServer()
        val on = ServerRepository(source, settings, clock)
        api.model = { ModelStatus(true, "v2", ModelMetrics(0.9, 0.9), 0.2) }
        assertEquals(WorkOutcome.DONE, on.refreshModelStatus())
        assertEquals("v2", settings.current().status.modelVersion)
        api.model = { throw IOException("x") }
        assertEquals(WorkOutcome.FAILED, on.refreshModelStatus())
        assertEquals("v2", settings.current().status.modelVersion)
    }

    private class FakeOffApiSource : ServerApiSource {
        override suspend fun api(requireEnabled: Boolean): ServerApi? = null
    }

    // ---- LabelSync ----

    private suspend fun TestScope.syncFixture(
        sendLabels: Boolean = true,
        enabled: Boolean = true,
        store: String = "settings",
    ): Pair<LabelSync, FakeDatasetDao> {
        val settings = testSettings(tmp.root, fakeAllowed = false, store = testStore(tmp.root, store))
        if (enabled) settings.enableServer()
        settings.setSendLabels(sendLabels)
        val dao = FakeDatasetDao()
        return LabelSync(dao, source, settings) to dao
    }

    @Test fun `nothing is sent while the server is off or sending is off`() = runTest {
        val (off, daoOff) = syncFixture(enabled = false)
        daoOff.rows += record("a", manual = 1)
        assertEquals(WorkOutcome.SKIPPED, off.run().outcome)
        val (noSend, daoNoSend) = syncFixture(sendLabels = false, store = "second")
        daoNoSend.rows += record("b", manual = 1)
        assertEquals(WorkOutcome.SKIPPED, noSend.run().outcome)
        assertTrue(api.uploadCalls.isEmpty())
        assertEquals(0, source.requests)
    }

    @Test fun `sensitive and unsafe rows are never sent`() = runTest {
        val (sync, dao) = syncFixture()
        dao.rows += record("ok", manual = 1)
        dao.rows += record("sens", sensitive = true, manual = 1)
        dao.rows += record("uns", unsafe = true, manual = 0)
        dao.rows += record("both", sensitive = true, unsafe = true, weak = 1, weakSource = "rule")
        val r = sync.run()
        assertEquals(1, r.sent)
        val sent = api.uploadCalls.single().items
        assertEquals(listOf("ok"), sent.map { it.id })
        assertTrue(dao.rows.first { it.id == "ok" }.synced)
        assertFalse(dao.rows.first { it.id == "sens" }.synced)
        assertFalse(dao.rows.first { it.id == "uns" }.synced)
        assertFalse(dao.rows.first { it.id == "both" }.synced)
    }

    @Test fun `sent rows carry the resolved label and are marked synced once`() = runTest {
        val (sync, dao) = syncFixture()
        dao.rows += record("m", manual = 1, weak = 0, weakSource = "rule")
        dao.rows += record("r", weak = 0, weakSource = "rule")
        dao.rows += record("b", weak = 1, weakSource = "behavior_click")
        dao.rows += record("none")
        dao.rows += record("done", manual = 1, synced = true)
        assertEquals(3, sync.run().sent)
        val byId = api.uploadCalls.single().items.associateBy { it.id }
        assertEquals(setOf("m", "r", "b"), byId.keys)
        assertEquals(Triple(1, "manual", 1.0), byId["m"]!!.let { Triple(it.label, it.labelSource, it.weight) })
        assertEquals(Triple(0, "rule", 0.6), byId["r"]!!.let { Triple(it.label, it.labelSource, it.weight) })
        assertEquals(Triple(1, "behavior_click", 0.4), byId["b"]!!.let { Triple(it.label, it.labelSource, it.weight) })
        assertEquals(0, sync.run().sent)
        assertEquals(1, api.uploadCalls.size)
    }

    @Test fun `at most 500 rows per run, oldest first`() = runTest {
        val (sync, dao) = syncFixture()
        repeat(520) { dao.rows += record("r%03d".format(it), manual = 1, postedAt = it.toLong()) }
        assertEquals(500, sync.run().sent)
        assertEquals(500, api.uploadCalls.single().items.size)
        assertEquals("r000", api.uploadCalls.single().items.first().id)
        assertEquals(20, dao.rows.count { !it.synced })
        assertEquals(20, sync.run().sent)
    }

    @Test fun `a failed upload marks nothing and reports failure`() = runTest {
        val (sync, dao) = syncFixture()
        dao.rows += record("a", manual = 1)
        api.upload = { throw IOException("offline") }
        assertEquals(WorkOutcome.FAILED, sync.run().outcome)
        assertFalse(dao.rows.single().synced)
        api.upload = { throw HttpException(Response.error<Any>(422, "".toResponseBody())) }
        assertEquals(WorkOutcome.FAILED, sync.run().outcome)
        assertFalse(dao.rows.single().synced)
    }

    @Test fun `a new manual label makes a synced row go out again`() = runTest {
        val (sync, dao) = syncFixture()
        dao.rows += record("a", weak = 0, weakSource = "rule")
        assertEquals(1, sync.run().sent)
        dao.setManualLabel("a", 1, 5L)
        assertFalse(dao.rows.single().synced)
        assertEquals(1, sync.run().sent)
        assertEquals("manual", api.uploadCalls.last().items.single().labelSource)
    }

    // ---- logging ----

    private val savedDebug = AppLog.debug
    private val savedSink = AppLog.sink

    @After fun restoreLog() {
        AppLog.debug = savedDebug
        AppLog.sink = savedSink
    }

    @Test fun `release logging drops notification content and exception messages`() {
        val sink = ListLogSink()
        AppLog.sink = sink
        AppLog.debug = false
        var evaluated = false
        AppLog.content { evaluated = true; "title=Mom text=secret" }
        AppLog.w("Classify failed", IOException("body had secret text"))
        AppLog.i("started")
        assertFalse(evaluated)
        assertEquals(listOf("Classify failed: IOException", "started"), sink.lines.map { it.second })
        assertTrue(sink.lines.none { "secret" in it.second })
    }

    @Test fun `debug logging keeps content`() {
        val sink = ListLogSink()
        AppLog.sink = sink
        AppLog.debug = true
        AppLog.content { "title=Mom" }
        assertEquals(listOf("title=Mom"), sink.lines.map { it.second })
    }
}
