package com.notifilter.dataset

import com.notifilter.anonymize.AnonymizedText
import com.notifilter.anonymize.SensitiveApps
import com.notifilter.classify.Action
import com.notifilter.classify.CompositeClassifier
import com.notifilter.classify.Classifier
import com.notifilter.classify.Decision
import com.notifilter.classify.DecisionSource
import com.notifilter.classify.NotificationInput
import com.notifilter.data.DatasetRecord
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DatasetAdminTest {
    private val dao = FakeDatasetDao()
    private val settings = FakeSettings()
    private val labeling = LabelingRepository(dao, DatasetRepository(dao, SensitiveApps(emptySet())), settings, MutableClock(1))
    private val admin = DatasetAdminRepository(dao, settings, labeling)

    private fun rec(id: String, manual: Int? = null) = DatasetRecord(
        id = id, dedupHash = "h$id", packageName = "p", appLabel = "P", category = null, channelId = null,
        anonTitle = "t", anonText = "x$id", postedAt = id.hashCode().toLong(), ruleDecision = "KEEP", ruleReason = "r",
        manualLabel = manual, sensitive = false, unsafe = false,
    )

    @Test fun `delete removes one row`() = runTest {
        dao.rows += rec("a")
        dao.rows += rec("b")
        assertTrue(admin.delete("a"))
        assertEquals(listOf("b"), dao.rows.map { it.id })
        assertFalse(admin.delete("a"))
    }

    @Test fun `delete drops the record from the undo stack`() = runTest {
        dao.rows += rec("a")
        labeling.label("a", true)
        assertTrue(labeling.observe().first().canUndo)
        admin.delete("a")
        dao.rows.clear()
        assertFalse(labeling.observe().first().canUndo)
    }

    @Test fun `clear empties the dataset and resets milestone, target and session queue`() = runTest {
        dao.rows += rec("a")
        dao.rows += rec("b")
        labeling.label("a", true)
        labeling.skip("b")
        settings.startNextBatch(500)
        settings.setMilestone350Notified(true)
        assertTrue(settings.current().labelingTarget > 350)

        assertTrue(admin.clear())

        assertTrue(dao.rows.isEmpty())
        assertFalse(settings.isMilestone350Notified())
        assertEquals(350, settings.current().labelingTarget)
        val state = labeling.observe().first()
        assertFalse(state.canUndo)
        assertNull(state.current)
        // New records after the reset start a fresh queue with nothing skipped.
        dao.rows += rec("c")
        assertEquals("c", labeling.observe().first().current?.id)
    }

    @Test fun `a failing database leaves the settings alone`() = runTest {
        val broken = object : com.notifilter.data.DatasetDao by dao {
            override suspend fun deleteAll(): Int = error("db down")
            override suspend fun deleteById(id: String): Int = error("db down")
        }
        settings.setMilestone350Notified(true)
        val a = DatasetAdminRepository(broken, settings, labeling)
        assertFalse(a.clear())
        assertTrue(settings.isMilestone350Notified())
        assertFalse(a.delete("x"))
    }

    // ---- a model answer is not a rule ----

    private val input = NotificationInput("k", "com.shop", "Shop", "T", "X", null, null, 1L, false)

    private fun repo() = DatasetRepository(dao, SensitiveApps(emptySet()))

    @Test fun `a model decision keeps the rule decision and gets no weak label`() = runTest {
        val unsure = object : Classifier {
            override suspend fun classify(input: NotificationInput, anon: AnonymizedText) =
                Decision(Action.KEEP, null, "Немає підстав прибирати", DecisionSource.RULE, false)
        }
        val model = object : Classifier {
            override suspend fun classify(input: NotificationInput, anon: AnonymizedText) =
                Decision(Action.REMOVE, 0.05f, "Модель: 95% шум", DecisionSource.MODEL, true)
        }
        val anon = AnonymizedText("T", "X")
        val d = CompositeClassifier(unsure, model) { true }.classify(input, anon)
        assertEquals(Action.REMOVE, d.action)
        repo().record(input, anon, d, emptySet())
        val r = dao.rows.single()
        assertEquals("KEEP", r.ruleDecision)
        assertEquals("Немає підстав прибирати", r.ruleReason)
        assertNull(r.weakLabel)
        assertNull(r.weakLabelSource)
    }

    @Test fun `a fallback after an unsure rule keeps the rule decision`() = runTest {
        val unsureRemove = object : Classifier {
            override suspend fun classify(input: NotificationInput, anon: AnonymizedText) =
                Decision(Action.REMOVE, null, "Евристика: бал -45", DecisionSource.RULE, false)
        }
        val boom = object : Classifier {
            override suspend fun classify(input: NotificationInput, anon: AnonymizedText): Decision = error("x")
        }
        val anon = AnonymizedText("T", "X")
        val d = CompositeClassifier(unsureRemove, boom) { true }.classify(input, anon)
        assertEquals(Action.KEEP, d.action)
        assertEquals(DecisionSource.FALLBACK, d.source)
        repo().record(input, anon, d, emptySet())
        assertEquals("REMOVE", dao.rows.single().ruleDecision)
        assertNull(dao.rows.single().weakLabel)
    }
}
