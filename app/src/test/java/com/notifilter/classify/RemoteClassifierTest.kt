package com.notifilter.classify

import com.notifilter.anonymize.AnonymizedText
import com.notifilter.anonymize.SensitiveApps
import com.notifilter.data.remote.ClassifyResponse
import com.notifilter.data.remote.ClassifyResult
import com.notifilter.data.remote.FakeApiSource
import com.notifilter.data.remote.FakeServerApi
import com.notifilter.data.remote.ServerSettingsSource
import com.notifilter.data.remote.enableServer
import com.notifilter.data.remote.testSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class RemoteClassifierTest {
    @get:Rule val tmp = TemporaryFolder()

    private val input = NotificationInput("k", "com.shop", "Shop", "Title", "Text", "PROMO", "Marketing", 5L, false)
    private val anon = AnonymizedText("Title", "Text [КОД]")
    private val api = FakeServerApi()
    private val source = FakeApiSource(api)
    private val sensitive = SensitiveApps(setOf("com.bank"))

    private suspend fun TestScope.classifier(threshold: Double = 0.85): Pair<RemoteClassifier, ServerSettingsSource> {
        val settings = testSettings(tmp.root, fakeAllowed = false)
        settings.enableServer()
        settings.setRemoveThreshold(threshold)
        return RemoteClassifier(source, settings, sensitive) to settings
    }

    private fun answer(p: Double) {
        api.classify = { r -> ClassifyResponse("v1", r.items.map { ClassifyResult(it.id, p) }) }
    }

    @Test fun `p at or below 1 minus threshold removes`() = runTest {
        val (c, _) = classifier(0.85)
        answer(0.15)
        val d = c.classify(input, anon)
        assertEquals(Action.REMOVE, d.action)
        assertEquals(DecisionSource.MODEL, d.source)
        assertEquals(0.15f, d.pImportant)
        assertTrue(d.confident)
        assertEquals("Модель: 85% шум", d.reason)
        answer(0.0)
        assertEquals(Action.REMOVE, c.classify(input, anon).action)
    }

    @Test fun `p above the line keeps`() = runTest {
        val (c, _) = classifier(0.85)
        answer(0.16)
        assertEquals(Action.KEEP, c.classify(input, anon).action)
        answer(1.0)
        val d = c.classify(input, anon)
        assertEquals(Action.KEEP, d.action)
        assertEquals(DecisionSource.MODEL, d.source)
    }

    @Test fun `threshold setting moves the line`() = runTest {
        val (c, _) = classifier(0.70)
        answer(0.35)
        assertEquals(Action.KEEP, c.classify(input, anon).action)
        answer(0.30)
        assertEquals(Action.REMOVE, c.classify(input, anon).action)
    }

    @Test fun `request carries anonymized fields and lower-case category`() = runTest {
        val (c, _) = classifier()
        c.classify(input, anon)
        val item = api.classifyCalls.single().items.single()
        assertEquals("com.shop", item.app)
        assertEquals("Shop", item.appLabel)
        assertEquals("promo", item.category)
        assertEquals("marketing", item.channel)
        assertEquals("Title", item.title)
        assertEquals("Text [КОД]", item.text)
    }

    @Test fun `any error gives KEEP FALLBACK`() = runTest {
        val (c, _) = classifier()
        val failures = listOf<suspend () -> Nothing>(
            { throw IOException("offline") },
            { throw HttpException(Response.error<Any>(401, "".toResponseBody())) },
            { throw HttpException(Response.error<Any>(409, "".toResponseBody())) },
            { throw HttpException(Response.error<Any>(422, "".toResponseBody())) },
            { throw IllegalStateException("bad json") },
        )
        for (f in failures) {
            api.classify = { f() }
            val d = c.classify(input, anon)
            assertEquals(Action.KEEP, d.action)
            assertEquals(DecisionSource.FALLBACK, d.source)
            assertNull(d.pImportant)
        }
    }

    @Test fun `timeout after 800 ms gives KEEP FALLBACK`() = runTest {
        val (c, _) = classifier()
        api.classify = { delay(5_000); ClassifyResponse("v1", emptyList()) }
        val d = c.classify(input, anon)
        assertEquals(DecisionSource.FALLBACK, d.source)
        assertEquals(Action.KEEP, d.action)
        assertEquals(800L, currentTime)
    }

    @Test fun `an answer just under the limit is used`() = runTest {
        val (c, _) = classifier()
        api.classify = { r -> delay(799); ClassifyResponse("v1", r.items.map { ClassifyResult(it.id, 0.05) }) }
        assertEquals(DecisionSource.MODEL, c.classify(input, anon).source)
    }

    @Test fun `answers without a usable result give FALLBACK`() = runTest {
        val (c, _) = classifier()
        api.classify = { ClassifyResponse("v1", emptyList()) }
        assertEquals(DecisionSource.FALLBACK, c.classify(input, anon).source)
        api.classify = { ClassifyResponse("v1", listOf(ClassifyResult("other-id", 0.0))) }
        assertEquals(DecisionSource.FALLBACK, c.classify(input, anon).source)
        for (bad in listOf(-0.1, 1.5, Double.NaN)) {
            answer(bad)
            assertEquals(DecisionSource.FALLBACK, c.classify(input, anon).source)
        }
    }

    @Test fun `no client and no call when the server is switched off`() = runTest {
        val settings = testSettings(tmp.root, fakeAllowed = false)
        val real = com.notifilter.data.remote.ServerClientFactory(settings)
        val c = RemoteClassifier(real, settings, sensitive)
        settings.setServerUrl("https://example.test")
        settings.setToken("t")
        val d = c.classify(input, anon)
        assertEquals(DecisionSource.FALLBACK, d.source)
        assertNull(real.api(requireEnabled = true))
    }

    @Test fun `sensitive apps are never sent`() = runTest {
        val (c, _) = classifier()
        val d = c.classify(input.copy(packageName = "com.bank"), anon)
        assertEquals(DecisionSource.FALLBACK, d.source)
        assertEquals(Action.KEEP, d.action)
        assertTrue(api.classifyCalls.isEmpty())
        assertEquals(0, source.requests)
    }

    @Test fun `unsafe text is never sent`() = runTest {
        val (c, _) = classifier()
        val d = c.classify(input, anon.copy(unsafe = true))
        assertEquals(DecisionSource.FALLBACK, d.source)
        assertTrue(api.classifyCalls.isEmpty())
        assertEquals(0, source.requests)
    }

    @Test fun `cancellation of the caller is not swallowed`() = runTest {
        val (c, _) = classifier()
        api.classify = { delay(10_000); ClassifyResponse("v1", emptyList()) }
        var result: Decision? = null
        val job = launch { result = c.classify(input, anon) }
        delay(100)
        job.cancel()
        job.join()
        assertNull(result)
        assertTrue(job.isCancelled)
    }

    @Test fun `fake classifier is deterministic and applies the threshold`() = runTest {
        val settings = testSettings(tmp.root)
        val fake = FakeRemoteClassifier(settings)
        val a = fake.classify(input, anon)
        val b = fake.classify(input, anon)
        assertEquals(a, b)
        assertEquals(DecisionSource.MODEL, a.source)
        val p = FakeRemoteClassifier.pFor("Title", "Text [КОД]")
        assertEquals(if (p <= 0.15) Action.REMOVE else Action.KEEP, a.action)
        assertTrue(p in 0.0..1.0)
    }

    @Test fun `configured classifier picks the fake only with the debug setting`() = runTest {
        val settings = testSettings(tmp.root)
        val real = object : Classifier {
            override suspend fun classify(input: NotificationInput, anon: AnonymizedText) = ModelDecision.fallback("real")
        }
        val fake = object : Classifier {
            override suspend fun classify(input: NotificationInput, anon: AnonymizedText) = ModelDecision.fallback("fake")
        }
        val c = ConfiguredRemoteClassifier(real, fake, settings)
        assertEquals("real", c.classify(input, anon).reason)
        settings.setUseFakeModel(true)
        assertEquals("fake", c.classify(input, anon).reason)
    }
}
