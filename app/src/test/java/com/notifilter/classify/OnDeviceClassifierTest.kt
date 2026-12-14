package com.notifilter.classify

import com.notifilter.anonymize.AnonymizedText
import com.notifilter.data.model.ClassifierSpec
import com.notifilter.data.model.FakeEncoders
import com.notifilter.data.model.InstalledModelSource
import com.notifilter.data.model.ModelState
import com.notifilter.data.model.ModelZip
import com.notifilter.data.model.modelJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OnDeviceClassifierTest {
    @get:Rule val tmp = TemporaryFolder()

    private val encoders = FakeEncoders()
    private var state = ModelState(useModel = true, revision = 0, thresholdOverride = null, directory = null)
    private val models = InstalledModelSource { state }
    private val model = OnDeviceClassifier(models, encoders, Dispatchers.Unconfined)

    private val unsure = Decision(Action.KEEP, null, "правила", DecisionSource.RULE, confident = false)
    private fun composite(rule: Decision = unsure) = CompositeClassifier(
        rules = object : Classifier {
            override suspend fun classify(input: NotificationInput, anon: AnonymizedText) = rule
        },
        remote = model,
        remoteEnabled = model::isEnabled,
    )

    private val input = NotificationInput(
        key = "k", packageName = "com.example.shop", appLabel = "Shop", title = "raw name", text = "raw 123456",
        category = "PROMO", channelId = "Marketing", postedAt = 0, isFromContact = false,
    )
    private val anon = AnonymizedText("[ВІДПРАВНИК]", "[КОД]", unsafe = false)

    private fun classify(rule: Decision = unsure) = runBlocking { composite(rule).classify(input, anon) }

    /** [first] = -1 is noise, 1 is important (see [ModelZip]). */
    private fun install(first: Float, revision: Int = 1, threshold: Double = 0.15) {
        val directory = tmp.newFolder("model$revision")
        File(directory, "classifier.json").writeText(ModelZip.classifier(threshold = threshold))
        File(directory, "encoder.onnx").writeText(first.toString())
        File(directory, "tokenizer.json").writeText("{}")
        state = state.copy(revision = revision, directory = directory)
    }

    @Test fun `without a model the rules decide`() {
        assertEquals(unsure, classify())
        assertEquals(0, encoders.created)
    }

    @Test fun `the model decides what the rules are unsure about, from the anonymized fields`() {
        install(-1f)
        val decision = classify()
        assertEquals(Action.REMOVE, decision.action)
        assertEquals(DecisionSource.MODEL, decision.source)
        assertEquals("Модель: 100% шум", decision.reason)
        assertTrue(decision.confident)
        assertEquals(Action.KEEP, decision.ruleAction)
        assertEquals("правила", decision.ruleReason)
        assertEquals(
            "query: [app: Shop] [cat: promo] [channel: marketing] [ВІДПРАВНИК]. [КОД]",
            encoders.texts.single(),
        )
    }

    @Test fun `an important notification is kept`() {
        install(1f)
        val decision = classify()
        assertEquals(Action.KEEP, decision.action)
        assertEquals("Модель: 100% важливо", decision.reason)
    }

    @Test fun `a confident rule never asks the model`() {
        install(-1f)
        val sure = unsure.copy(confident = true)
        assertEquals(sure, classify(sure))
        assertEquals(0, encoders.created)
    }

    @Test fun `the model is loaded once and replaced or freed when the settings change`() {
        install(-1f)
        repeat(3) { classify() }
        assertEquals(1, encoders.created)

        install(1f, revision = 2)
        assertEquals(Action.KEEP, classify().action)
        assertEquals(2, encoders.created)
        assertEquals(1, encoders.closed)

        state = state.copy(useModel = false)
        assertEquals(unsure, classify())
        assertEquals(2, encoders.closed)
    }

    @Test fun `the threshold setting overrides the model's`() {
        install(0f) // p = 0.5
        assertEquals(Action.KEEP, classify().action)
        state = state.copy(thresholdOverride = 0.5)
        assertEquals(Action.REMOVE, classify().action)
    }

    @Test fun `a model that does not load leaves the rules in charge and is not tried again`() {
        install(-1f)
        encoders.failToCreate = UnsatisfiedLinkError("no native library")
        assertEquals(unsure, classify())
        encoders.failToCreate = null
        assertEquals(unsure, classify())
        assertEquals(0, encoders.created)

        install(-1f, revision = 2)
        assertEquals(Action.REMOVE, classify().action)
    }

    @Test fun `a failed inference leaves the rules in charge`() {
        install(-1f)
        encoders.failToEmbed = OutOfMemoryError()
        assertEquals(unsure, classify())
        encoders.failToEmbed = IllegalStateException()
        assertEquals(unsure, classify())
    }

    @Test fun `broken classifier files leave the rules in charge`() {
        install(-1f)
        File(state.directory, "classifier.json").writeText("{")
        assertEquals(unsure, classify())
        assertFalse(runBlocking { model.isEnabled() })
    }

    @Test fun `unreadable settings leave the rules in charge`() {
        val failing = OnDeviceClassifier({ throw java.io.IOException("disk") }, encoders, Dispatchers.Unconfined)
        val composite = CompositeClassifier(
            rules = object : Classifier {
                override suspend fun classify(input: NotificationInput, anon: AnonymizedText) = unsure
            },
            remote = failing,
            remoteEnabled = failing::isEnabled,
        )
        assertEquals(unsure, runBlocking { composite.classify(input, anon) })
    }

    @Serializable
    private data class ScoreCase(val classifier: ClassifierSpec, val embedding: List<Float>, val p_important: Double)

    @Test fun `the score formula matches the Python one`() {
        val cases = modelJson.decodeFromString<List<ScoreCase>>(
            File("../server/tests/fixtures/score_cases.json").readText(),
        )
        assertTrue(cases.any { it.classifier.calibration != null } && cases.any { it.classifier.calibration == null })
        for (case in cases) {
            assertEquals(case.p_important, case.classifier.pImportant(case.embedding.toFloatArray()), 1e-9)
        }
    }
}
