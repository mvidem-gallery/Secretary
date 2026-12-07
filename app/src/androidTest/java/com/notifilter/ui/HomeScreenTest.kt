package com.notifilter.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.notifilter.classify.Action
import com.notifilter.classify.DecisionSource
import com.notifilter.data.JournalEntry
import com.notifilter.ui.home.HomeScreen
import com.notifilter.ui.home.HomeUiState
import com.notifilter.ui.state.DatasetProgressUi
import com.notifilter.ui.theme.NotiFilterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HomeScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(
        state: HomeUiState,
        access: Boolean = true,
        onLabel: () -> Unit = {},
        onFilter: (Boolean) -> Unit = {},
    ) = compose.setContent {
        NotiFilterTheme {
            HomeScreen(state, listenerAccess = access, onFixAccess = {}, onLabel = onLabel, onSetFilterEnabled = onFilter)
        }
    }

    private val entry = JournalEntry(
        id = 1, notificationKey = "k", packageName = "com.example.shop", appLabel = "Shop", title = "Знижки до 50%",
        text = "Тільки сьогодні", category = null, channelId = null, postedAt = 0L, action = Action.REMOVE,
        reason = "Слово \"знижк\"", source = DecisionSource.RULE, pImportant = null, createdAt = 0L,
    )

    @Test
    fun showsTodayCountersAndTrainingProgressFromStub() {
        show(HomeUiState(keptToday = 7, removedToday = 3, snoozedToday = 1, progress = DatasetProgressUi(0)))
        compose.onNodeWithText("7").assertIsDisplayed()
        compose.onNodeWithText("3").assertIsDisplayed()
        compose.onNodeWithText("Лишено").assertIsDisplayed()
        compose.onNodeWithText("Прибрано").assertIsDisplayed()
        compose.onNodeWithText("Відкладено").assertIsDisplayed()
        compose.onNodeWithText("0 / 350 сповіщень зібрано").assertIsDisplayed()
    }

    @Test
    fun filterSwitchReflectsStateAndReportsToggle() {
        var last: Boolean? = null
        show(HomeUiState(filterEnabled = false), onFilter = { last = it })
        compose.onNodeWithTag("filter_switch").assertIsOff().assertIsEnabled()
        compose.onNodeWithText("Фільтр вимкнено").assertIsDisplayed()
        compose.onNodeWithText("нічого не прибирається", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("filter_switch").performClick()
        assertEquals(true, last)
    }

    @Test
    fun filterSwitchIsOnByDefault() {
        show(HomeUiState())
        compose.onNodeWithTag("filter_switch").assertIsOn()
        compose.onAllNodesWithText("Фільтр вимкнено").assertCountEquals(0)
    }

    @Test
    fun labelButtonAppearsOnlyAtTarget() {
        show(HomeUiState(progress = DatasetProgressUi(200)))
        compose.onAllNodesWithText("Розмітити").assertCountEquals(0)
    }

    @Test
    fun labelButtonCallsBackWhenTargetReached() {
        var clicked = false
        show(HomeUiState(progress = DatasetProgressUi(350)), onLabel = { clicked = true })
        compose.onNodeWithText("Розмітити").performClick()
        assertTrue(clicked)
    }

    @Test
    fun aiModeIsInactiveWithHintUntilModelAvailable() {
        show(HomeUiState())
        compose.onNodeWithText("Правила + ШІ").assertIsDisplayed()
        compose.onNodeWithTag("mode_rules_ai").assertIsNotEnabled()
        compose.onNodeWithTag("mode_hint").assertIsDisplayed()
    }

    @Test
    fun aiModeSelectableWhenModelAvailable() {
        show(HomeUiState(aiAvailable = true))
        compose.onNodeWithTag("mode_rules_ai").assertIsEnabled()
    }

    @Test
    fun aiModeShownActiveWhenModelEnabled() {
        show(HomeUiState(aiEnabled = true, aiAvailable = true))
        compose.onNodeWithTag("mode_rules_ai").assertIsSelected()
    }

    @Test
    fun recentRemovedShowsDisabledActions() {
        show(HomeUiState(recentRemoved = listOf(entry)))
        compose.onNodeWithText("Знижки до 50%").assertIsDisplayed()
        compose.onNodeWithText("Повернути").assertIsEnabled()
        compose.onNodeWithText("Це було важливо").assertIsEnabled()
    }

    @Test
    fun bannerShownWhenListenerAccessLost() {
        show(HomeUiState(), access = false)
        compose.onNodeWithTag("access_banner").assertIsDisplayed()
    }
}
