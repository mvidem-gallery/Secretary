package com.notifilter.acceptance

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.notifilter.anonymize.PassThroughAnonymizer
import com.notifilter.anonymize.SensitiveApps
import com.notifilter.classify.CompositeClassifier
import com.notifilter.classify.ConfiguredRemoteClassifier
import com.notifilter.classify.FakeRemoteClassifier
import com.notifilter.classify.RemoteClassifier
import com.notifilter.classify.RuleClassifier
import com.notifilter.classify.RuleSettings
import com.notifilter.data.remote.FakeApiSource
import com.notifilter.data.remote.FakeServerApi
import com.notifilter.data.remote.LabelSync
import com.notifilter.data.remote.ServerClientFactory
import com.notifilter.data.remote.ServerRepository
import com.notifilter.data.remote.ServerSettingsRepository
import com.notifilter.data.remote.ServerSettingsSource
import com.notifilter.data.remote.WorkOutcome
import com.notifilter.data.remote.enableServer
import com.notifilter.data.remote.testCipher
import com.notifilter.data.remote.testSettings
import com.notifilter.dataset.DatasetRepository
import com.notifilter.dataset.FakeDatasetDao
import com.notifilter.dataset.FakeJournalDao
import com.notifilter.dataset.FakeSettings
import com.notifilter.dataset.MilestoneChecker
import com.notifilter.dataset.MutableClock
import com.notifilter.dataset.inMemoryDb
import com.notifilter.dataset.notification
import com.notifilter.notify.DatasetNotifier
import com.notifilter.pipeline.FakeCounters
import com.notifilter.pipeline.FilterPipeline
import com.notifilter.pipeline.NotificationActuator
import com.notifilter.work.BackgroundScheduler
import com.notifilter.work.NotiFilterInitializer
import com.notifilter.work.WorkManagerHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Spec 15, criteria 6 and 7: with the server off or not configured there is no network call and no network worker. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ServerOffAcceptanceTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = MutableClock(1_000L)

    private suspend fun TestScope.exerciseEverything(settings: ServerSettingsSource): Pair<FakeApiSource, FakeServerApi> {
        val api = FakeServerApi()
        val source = FakeApiSource(api)
        val db = inMemoryDb()
        try {
            val rules = RuleSettings(emptyList(), emptyList())
            val classifier = CompositeClassifier(
                rules = RuleClassifier({ rules }, db.appStatsDao(), clock),
                remote = ConfiguredRemoteClassifier(
                    RemoteClassifier(source, settings, SensitiveApps(emptySet())),
                    FakeRemoteClassifier(settings),
                    settings,
                ),
                remoteEnabled = { settings.current().serverEnabled },
            )
            val pipeline = FilterPipeline(
                PassThroughAnonymizer(), classifier, { rules }, FakeJournalDao(), db.appStatsDao(),
                DatasetRepository(FakeDatasetDao(), SensitiveApps(emptySet())), clock, FakeCounters(), "com.notifilter",
            )
            val actuator = object : NotificationActuator {
                override fun cancel(key: String) = Unit
                override fun snooze(key: String, durationMs: Long) = Unit
            }
            // Nothing matches any rule, so these are exactly the cases the model would be asked about.
            repeat(3) { pipeline.process(notification(key = "k$it", title = "Новини", text = "Випуск $it"), actuator) }
        } finally {
            db.close()
        }
        return source to api
    }

    @Test fun `with the server switched off nothing asks for a client or calls the server`() = runTest {
        val settings = testSettings(tmp.root, fakeAllowed = false)
        settings.setServerUrl("https://example.test")
        settings.setToken("t")
        settings.setSendLabels(true)
        val (source, api) = exerciseEverything(settings)
        assertEquals(0, source.requests)
        assertEquals(WorkOutcome.SKIPPED, LabelSync(FakeDatasetDao(), source, settings).run().outcome)
        assertEquals(0, source.requests)
        val real = ServerClientFactory(settings)
        assertNull(real.api())
        assertEquals(WorkOutcome.SKIPPED, ServerRepository(real, settings, clock).refreshModelStatus())
        assertTrue(api.classifyCalls.isEmpty())
    }

    @Test fun `with no server configured the switch cannot be turned on and no client exists`() = runTest {
        val settings = testSettings(tmp.root, fakeAllowed = false)
        assertEquals(false, settings.setServerEnabled(true))
        val real = ServerClientFactory(settings)
        assertNull(real.api(requireEnabled = false))
        val (source, _) = exerciseEverything(settings)
        assertEquals(0, source.requests)
    }

    private class CountingHolder(private val context: Context) : WorkManagerHolder {
        val calls = AtomicInteger()
        override fun get(): WorkManager = WorkManager.getInstance(context).also { calls.incrementAndGet() }
    }

    private fun live(name: String): List<WorkInfo> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(name).get().filterNot { it.state.isFinished }

    private fun await(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out waiting for $what" }
            Thread.sleep(20)
        }
    }

    private fun serverWork() = live(BackgroundScheduler.MODEL_STATUS) + live(BackgroundScheduler.LABEL_SYNC)

    /** One test for the whole sequence: WorkManager is a process-wide singleton. */
    @Test fun `app start and settings changes enqueue no network worker until a server is configured and on`() = runBlocking {
        WorkManager.initialize(context, Configuration.Builder().build())
        // Real dispatchers: the initializer collects on its own scope while this test thread waits.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "work.preferences_pb") }
        val settings = ServerSettingsRepository(store, testCipher(), true)
        val holder = CountingHolder(context)
        val notifier = object : DatasetNotifier {
            override fun showMilestone() = false
            override fun showLabelingReminder() = false
        }
        val appSettings = FakeSettings()
        NotiFilterInitializer(
            context, BackgroundScheduler(holder, clock), appSettings,
            MilestoneChecker(FakeDatasetDao(), appSettings, notifier), settings,
        ).start()

        // Cleanup, summary and server scheduling each ask for the WorkManager once.
        await("start-up scheduling") { holder.calls.get() >= 3 }
        Thread.sleep(300)
        assertEquals(emptyList<WorkInfo>(), serverWork())

        var before = holder.calls.get()
        settings.setSendLabels(true)
        await("send-labels change") { holder.calls.get() > before }
        Thread.sleep(300)
        assertEquals(emptyList<WorkInfo>(), serverWork())

        // Debug "model active" mode: the switch is on, but there is no server to talk to.
        before = holder.calls.get()
        settings.setUseFakeModel(true)
        assertTrue(settings.setServerEnabled(true))
        Thread.sleep(500)
        assertEquals(emptyList<WorkInfo>(), serverWork())

        // Control: a configured server that is switched on does get both workers.
        settings.setUseFakeModel(false)
        settings.enableServer()
        await("server workers") { serverWork().size == 2 }
    }
}
