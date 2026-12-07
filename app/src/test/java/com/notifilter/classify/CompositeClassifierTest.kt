package com.notifilter.classify

import com.notifilter.anonymize.AnonymizedText
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class CompositeClassifierTest {
    private val input = NotificationInput("k", "p", "A", "t", "x", null, null, 0L, false)
    private val anon = AnonymizedText("t", "x")

    private fun fixed(d: Decision) = object : Classifier {
        override suspend fun classify(input: NotificationInput, anon: AnonymizedText) = d
    }

    private val throwing = object : Classifier {
        override suspend fun classify(input: NotificationInput, anon: AnonymizedText): Decision = error("boom")
    }

    private val unsure = Decision(Action.KEEP, null, "r", DecisionSource.RULE, false)
    private val sure = Decision(Action.REMOVE, null, "r", DecisionSource.RULE, true)
    private val model = Decision(Action.REMOVE, 0.1f, "m", DecisionSource.MODEL, true)

    @Test fun `rule exception gives KEEP fallback`() = runTest {
        val d = CompositeClassifier(throwing).classify(input, anon)
        assertEquals(Action.KEEP, d.action)
        assertEquals(DecisionSource.FALLBACK, d.source)
    }

    @Test fun `remote ignored when disabled`() = runTest {
        assertEquals(unsure, CompositeClassifier(fixed(unsure), fixed(model)) { false }.classify(input, anon))
    }

    @Test fun `remote ignored when rules are confident`() = runTest {
        assertEquals(sure, CompositeClassifier(fixed(sure), fixed(model)) { true }.classify(input, anon))
    }

    @Test fun `remote used when enabled and rules unsure`() = runTest {
        assertEquals(
            model.copy(ruleAction = Action.KEEP, ruleReason = "r"),
            CompositeClassifier(fixed(unsure), fixed(model)) { true }.classify(input, anon),
        )
    }

    @Test fun `remote exception gives KEEP fallback`() = runTest {
        val d = CompositeClassifier(fixed(unsure), throwing) { true }.classify(input, anon)
        assertEquals(Action.KEEP, d.action)
        assertEquals(DecisionSource.FALLBACK, d.source)
    }
}
