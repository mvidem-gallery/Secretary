package com.notifilter.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.notifilter.classify.Action
import com.notifilter.classify.DecisionSource
import com.notifilter.data.JournalEntry
import com.notifilter.ui.journal.JournalScreen
import com.notifilter.ui.journal.buildJournalState
import com.notifilter.ui.theme.NotiFilterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class JournalScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val clock = Clock.fixed(Instant.parse("2026-12-07T12:00:00Z"), ZoneOffset.UTC)
    private val entry = JournalEntry(
        id = 42, notificationKey = "k", packageName = "com.example.shop", appLabel = "Shop", title = "Знижки до 50%",
        text = "Тільки сьогодні", category = null, channelId = null, postedAt = clock.millis(), action = Action.REMOVE,
        reason = "Слово \"знижк\"", source = DecisionSource.RULE, pImportant = null, createdAt = 0L,
    )

    @Test
    fun restoreButtonRestoresTheEntry() {
        var restored: Long? = null
        compose.setContent {
            NotiFilterTheme {
                JournalScreen(
                    state = buildJournalState(listOf(entry), "", null, clock),
                    today = clock.instant().atZone(clock.zone).toLocalDate(),
                    onQuery = {}, onAppFilter = {}, onAlwaysKeep = {},
                    onRestore = { restored = it },
                )
            }
        }
        compose.onNodeWithText("Повернути").performClick()
        assertEquals(42L, restored)
    }
}
