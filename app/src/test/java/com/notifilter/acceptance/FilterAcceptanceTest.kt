package com.notifilter.acceptance

import com.notifilter.anonymize.AnonymizedText
import com.notifilter.anonymize.PassThroughAnonymizer
import com.notifilter.anonymize.SensitiveApps
import com.notifilter.classify.Action
import com.notifilter.classify.Classifier
import com.notifilter.classify.Decision
import com.notifilter.classify.DecisionSource
import com.notifilter.classify.KeywordLists
import com.notifilter.classify.NotificationInput
import com.notifilter.classify.QuietHours
import com.notifilter.classify.RuleClassifier
import com.notifilter.classify.RuleSettings
import com.notifilter.data.AppMode
import com.notifilter.data.AppStats
import com.notifilter.data.AppStatsDao
import com.notifilter.data.repo.ProfileApps
import com.notifilter.dataset.DatasetRepository
import com.notifilter.dataset.FakeDatasetDao
import com.notifilter.dataset.FakeJournalDao
import com.notifilter.dataset.MutableClock
import com.notifilter.pipeline.FakeCounters
import com.notifilter.pipeline.FilterPipeline
import com.notifilter.pipeline.NotificationActuator
import com.notifilter.pipeline.PipelineOutcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

/**
 * Spec 15, criterion 1: promotions are removed; codes, calls and messengers are never removed, whatever the rules
 * or the classifier say.
 */
class FilterAcceptanceTest {

    private class Stats(var value: AppStats? = null) : AppStatsDao {
        override suspend fun get(packageName: String) = value
        override fun observeAll(): Flow<List<AppStats>> = emptyFlow()
        override suspend fun insertIfAbsent(stats: AppStats) = Unit
        override suspend fun bumpShown(packageName: String, label: String, now: Long) = Unit
        override suspend fun bumpClicked(packageName: String) = Unit
        override suspend fun bumpSwiped(packageName: String) = Unit
        override suspend fun bumpRestored(packageName: String) = Unit
    }

    private class Actuator : NotificationActuator {
        val touched = mutableListOf<String>()
        override fun cancel(key: String) { touched += "cancel:$key" }
        override fun snooze(key: String, durationMs: Long) { touched += "snooze:$key" }
    }

    private val keywords = KeywordLists.parse(File("src/main/res/raw/default_keywords.json").readText(Charsets.UTF_8))
    private val messengers =
        ProfileApps.parse(File("src/main/res/raw/profile_apps.json").readText(Charsets.UTF_8)).messengers
    private val clock = MutableClock(Instant.parse("2026-12-07T12:00:00Z").toEpochMilli())
    private val stats = Stats()
    private val dataset = FakeDatasetDao()
    private val journal = FakeJournalDao()
    private val actuator = Actuator()
    private var settings = RuleSettings(keywords.green, keywords.red)

    private fun pipeline(classifier: Classifier = RuleClassifier({ settings }, stats, clock)) = FilterPipeline(
        PassThroughAnonymizer(), classifier, { settings }, journal, stats,
        DatasetRepository(dataset, SensitiveApps(emptySet())), clock, FakeCounters(), "com.notifilter",
    )

    private fun classifierSaying(action: Action) = object : Classifier {
        override suspend fun classify(input: NotificationInput, anon: AnonymizedText) =
            Decision(action, 0.0f, "Модель: 100% шум", DecisionSource.MODEL, true, snoozeMs = 60_000L)
    }

    private fun n(
        key: String, pkg: String, title: String, text: String,
        category: String? = null, channel: String? = null, contact: Boolean = false,
    ) = NotificationInput(key, pkg, pkg, title, text, category, channel, 1L, contact)

    private val promos = listOf(
        n("sale", "com.shop", "Shop", "Знижки до 50% тільки сьогодні", category = "promo"),
        n("promocode", "com.shop", "Магазин", "Промокод на 1000 грн тільки сьогодні"),
        n("shopping", "com.shop", "Shop", "Shopping weekend 2026: big deals"),
        n("spinner", "com.game", "Game", "Spin the wheel, 5000 free coins"),
        n("channel", "com.shop", "Shop", "Новинки тижня", channel = "marketing"),
        n("recommend", "com.video", "Для вас", "Новий серіал", category = "recommendation"),
        n("fake-msg", "com.shop", "Shop", "Акція дня", category = "msg"),
    )

    private val calls = listOf(
        n("call", "com.some.voip", "Знижка", "Акція", category = "call"),
        n("missed", "com.some.voip", "Пропущений", "Акція", category = "missed_call"),
        n("dialer", "com.google.android.dialer", "Пропущений виклик", "Акція"),
        n("telecom", "com.android.server.telecom", "Пропущений виклик", "+380 sale"),
    )

    private val codes = listOf(
        n("c-uk", "com.x", "Банк", "Ваш код підтвердження: 482913"),
        n("c-en", "com.x", "Service", "Your verification code is 123456"),
        n("c-before", "com.x", "Вхід", "123456 — ваш пароль для входу, знижка"),
        n("c-pass", "com.x", "Акція", "Your passcode is 5521"),
        n("c-dash", "com.x", "Sale", "Код: 123-456"),
        n("c-space", "com.x", "Sale", "OTP 884 213"),
        n("c-pin", "com.x", "Sale", "Ваш пінкод 4821"),
    )

    private val chats = messengers.mapIndexed { i, pkg -> n("m$i", pkg, "Друг", "Глянь, знижки 50%") } +
        n("other-chat", "org.unknown.chat", "Олена", "Тут акція", category = "msg", contact = true)

    /** Everything the user and the app's own statistics can set against a notification. */
    private fun hostileSettings(notifications: List<NotificationInput>) {
        settings = RuleSettings(
            greenKeywords = emptyList(),
            redKeywords = keywords.red,
            appModes = notifications.associate { it.packageName to AppMode.REMOVE },
            removeSnoozeMinutes = 30,
        )
        stats.value = AppStats("x", "x", shown = 100, clicked = 0, swiped = 100, windowCount = 50)
    }

    private suspend fun assertUntouched(all: List<NotificationInput>, p: FilterPipeline) {
        for (i in all) assertEquals(i.key, PipelineOutcome.KEPT, p.process(i, actuator))
        assertEquals(emptyList<String>(), actuator.touched)
        assertTrue(journal.rows.isEmpty())
    }

    @Test fun `promotions are removed with a reason under the default settings`() = runTest {
        val p = pipeline()
        for (i in promos) assertEquals(i.key, PipelineOutcome.REMOVED, p.process(i, actuator))
        assertEquals(promos.map { "cancel:${it.key}" }, actuator.touched)
        assertTrue(journal.rows.all { it.reason.isNotBlank() })
    }

    @Test fun `calls survive every rule the user can set`() = runTest {
        hostileSettings(calls)
        assertUntouched(calls, pipeline())
    }

    @Test fun `codes survive every rule the user can set`() = runTest {
        hostileSettings(codes)
        assertUntouched(codes, pipeline())
    }

    @Test fun `messengers survive every rule the user can set`() = runTest {
        hostileSettings(chats)
        assertUntouched(chats, pipeline())
    }

    @Test fun `calls codes and messengers survive a classifier that says REMOVE`() = runTest {
        settings = settings.copy(removeSnoozeMinutes = 30)
        assertUntouched(calls + codes + chats, pipeline(classifierSaying(Action.REMOVE)))
    }

    @Test fun `calls and codes are not even snoozed`() = runTest {
        assertUntouched(calls + codes, pipeline(classifierSaying(Action.SNOOZE)))
    }

    @Test fun `messengers still follow quiet hours, which bring them back`() = runTest {
        settings = settings.copy(quietHours = QuietHours(true, 0, 23 * 60))
        val chat = n("q", "org.telegram.messenger", "Друг", "Привіт")
        assertEquals(PipelineOutcome.SNOOZED, pipeline().process(chat, actuator))
        assertEquals(listOf("snooze:q"), actuator.touched)
    }

    /** The guard overrides a removal, so it must not teach the model that the notification is important or noise. */
    @Test fun `an overridden removal is stored as kept without a weak label`() = runTest {
        pipeline().process(n("p", "com.viber.voip", "Viber", "Знижки до 50%"), actuator)
        val row = dataset.rows.single()
        assertEquals("KEEP", row.ruleDecision)
        assertNull(row.weakLabel)
    }
}
