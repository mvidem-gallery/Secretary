package com.notifilter.classify

import com.notifilter.anonymize.AnonymizedText
import com.notifilter.data.AppMode
import com.notifilter.data.AppStats
import com.notifilter.data.AppStatsDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class RuleClassifierTest {

    private class FakeStatsDao(var stats: AppStats? = null) : AppStatsDao {
        override suspend fun get(packageName: String) = stats
        override fun observeAll(): Flow<List<AppStats>> = emptyFlow()
        override suspend fun insertIfAbsent(stats: AppStats) = Unit
        override suspend fun bumpShown(packageName: String, label: String, now: Long) = Unit
        override suspend fun bumpClicked(packageName: String) = Unit
        override suspend fun bumpSwiped(packageName: String) = Unit
        override suspend fun bumpRestored(packageName: String) = Unit
    }

    private val keywords = KeywordLists.parse(
        File("src/main/res/raw/default_keywords.json").readText(Charsets.UTF_8),
    )

    private var settings = RuleSettings(keywords.green, keywords.red)
    private val statsDao = FakeStatsDao()
    private var nowMillis = Instant.parse("2026-12-06T12:00:00Z").toEpochMilli()

    private val clock = object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant(): Instant = Instant.ofEpochMilli(nowMillis)
    }

    private val classifier = RuleClassifier({ settings }, statsDao, clock)

    private fun input(
        title: String = "Title",
        text: String = "Body",
        pkg: String = "com.example",
        category: String? = null,
        channel: String? = null,
        fromContact: Boolean = false,
    ) = NotificationInput("k", pkg, "App", title, text, category, channel, 0L, fromContact)

    private suspend fun run(i: NotificationInput) = classifier.classify(i, AnonymizedText(i.title, i.text))

    @Test fun `default keyword file parses and is non-empty`() {
        assertTrue(keywords.green.isNotEmpty() && keywords.red.isNotEmpty())
    }

    @Test fun `rule 1 call category keeps even with red keyword`() = runTest {
        val d = run(input(text = "знижка 50%", category = "call"))
        assertEquals(Action.KEEP, d.action)
        assertTrue(d.confident)
        assertEquals(DecisionSource.RULE, d.source)
    }

    @Test fun `rule 1 covers all listed categories`() = runTest {
        for (c in listOf("call", "alarm", "reminder", "navigation", "transport", "CALL")) {
            assertEquals(c, Action.KEEP, run(input(category = c)).action)
        }
    }

    @Test fun `rule 2 always mode beats remove keywords and quiet hours`() = runTest {
        settings = settings.copy(
            appModes = mapOf("com.example" to AppMode.ALWAYS),
            quietHours = QuietHours(true, 0, 23 * 60 + 59),
        )
        val d = run(input(text = "Розпродаж"))
        assertEquals(Action.KEEP, d.action)
        assertTrue(d.confident)
    }

    @Test fun `rule 3 important contact keeps even in remove mode`() = runTest {
        settings = settings.copy(
            importantContacts = setOf("мама"),
            appModes = mapOf("com.example" to AppMode.REMOVE),
        )
        assertEquals(Action.KEEP, run(input(title = "Мама")).action)
    }

    @Test fun `rule 4 green keyword beats remove mode and red keyword`() = runTest {
        settings = settings.copy(appModes = mapOf("com.example" to AppMode.REMOVE))
        val d = run(input(text = "Знижка на доставку"))
        assertEquals(Action.KEEP, d.action)
        assertTrue(d.reason.contains("доставк"))
    }

    @Test fun `rule 4 confirmation code pattern`() = runTest {
        assertEquals(Action.KEEP, run(input(text = "Ваш 6482 для входу, нікому не кажіть. Code: 482913")).action)
        assertTrue(KeywordMatcher.looksLikeConfirmationCode("482913 is your verification number"))
        assertFalse(KeywordMatcher.looksLikeConfirmationCode("Сьогодні 2026 рік"))
    }

    @Test fun `rule 5 remove mode removes`() = runTest {
        settings = settings.copy(appModes = mapOf("com.example" to AppMode.REMOVE))
        val d = run(input())
        assertEquals(Action.REMOVE, d.action)
        assertTrue(d.confident)
    }

    @Test fun `rule 6 red keyword removes`() = runTest {
        val d = run(input(text = "Нові Знижки тільки сьогодні"))
        assertEquals(Action.REMOVE, d.action)
        assertTrue(d.confident)
        assertTrue(d.reason.contains("знижк"))
    }

    @Test fun `rule 6 percent sign matches anywhere`() = runTest {
        assertEquals(Action.REMOVE, run(input(text = "тільки -30%")).action)
    }

    @Test fun `rule 6 stems match word start only`() = runTest {
        assertEquals(Action.KEEP, run(input(text = "wholesale ticket")).action)
        assertEquals(Action.REMOVE, run(input(text = "Big SALE now")).action)
    }

    @Test fun `rule 7 promo category removes`() = runTest {
        assertEquals(Action.REMOVE, run(input(category = "promo")).action)
        assertEquals(Action.REMOVE, run(input(category = "recommendation")).action)
    }

    @Test fun `rule 7 channel id markers remove`() = runTest {
        for (ch in listOf("promo_updates", "Marketing", "recommendations")) {
            assertEquals(ch, Action.REMOVE, run(input(channel = ch)).action)
        }
    }

    @Test fun `rule 8 quiet hours snooze until end of window`() = runTest {
        nowMillis = Instant.parse("2026-12-06T23:00:00Z").toEpochMilli()
        settings = settings.copy(quietHours = QuietHours(true, 22 * 60, 7 * 60))
        val d = run(input())
        assertEquals(Action.SNOOZE, d.action)
        assertTrue(d.confident)
        assertEquals(8 * 60 * 60_000L, d.snoozeMs)
    }

    @Test fun `rule 8 early morning part of overnight window`() = runTest {
        nowMillis = Instant.parse("2026-12-06T06:30:00Z").toEpochMilli()
        settings = settings.copy(quietHours = QuietHours(true, 22 * 60, 7 * 60))
        assertEquals(30 * 60_000L, run(input()).snoozeMs)
    }

    @Test fun `rule 8 inactive outside window or when disabled`() = runTest {
        settings = settings.copy(quietHours = QuietHours(true, 22 * 60, 7 * 60))
        assertEquals(Action.KEEP, run(input()).action) // 12:00 is outside
        nowMillis = Instant.parse("2026-12-06T23:00:00Z").toEpochMilli()
        settings = settings.copy(quietHours = QuietHours(false, 22 * 60, 7 * 60))
        assertEquals(Action.KEEP, run(input()).action)
    }

    @Test fun `rule 8 is after red keyword rule`() = runTest {
        nowMillis = Instant.parse("2026-12-06T23:00:00Z").toEpochMilli()
        settings = settings.copy(quietHours = QuietHours(true, 22 * 60, 7 * 60))
        assertEquals(Action.REMOVE, run(input(text = "акція")).action)
    }

    @Test fun `rule 9 heuristic removes unsure when score at or below minus 40`() = runTest {
        statsDao.stats = AppStats("com.example", "App", shown = 20, swiped = 20, windowCount = 11)
        val d = run(input(category = "promo_like"))
        // swiped 100% (-30) + busy (-15) = -45
        assertEquals(Action.REMOVE, d.action)
        assertFalse(d.confident)
        assertNull(d.pImportant)
    }

    @Test fun `rule 10 default keeps and is not confident`() = runTest {
        val d = run(input())
        assertEquals(Action.KEEP, d.action)
        assertFalse(d.confident)
    }

    // Heuristic table (5.3)
    @Test fun `heuristic scores`() {
        fun s(i: NotificationInput, st: AppStats? = null) = HeuristicScorer.score(i, st)
        assertEquals(40, s(input(category = "msg", fromContact = true)))
        assertEquals(0, s(input(category = "msg", fromContact = false)))
        assertEquals(-40, s(input(category = "promo")))
        assertEquals(30, s(input(), AppStats("p", "a", shown = 4, clicked = 2)))
        assertEquals(0, s(input(), AppStats("p", "a", shown = 4, clicked = 1)))
        assertEquals(-30, s(input(), AppStats("p", "a", shown = 10, swiped = 8)))
        assertEquals(0, s(input(), AppStats("p", "a", shown = 9, swiped = 9))) // below minimum sample
        assertEquals(-15, s(input(), AppStats("p", "a", windowCount = 11)))
        assertEquals(0, s(input(), AppStats("p", "a", windowCount = 10)))
        assertEquals(25, s(input(), AppStats("p", "a", restored = 1)))
    }
}
