package com.notifilter.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.performScrollTo
import com.notifilter.ui.model.ModelUiState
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

    private val active = ModelUiState.Active(
        version = "2026-12-10", trainedAt = "10.12.2026", recall = 0.98, threshold = 0.12f, useModel = true,
    )

    @Test
    fun trainingProgressFollowsTheTargetItIsGiven() {
        show(HomeUiState(progress = DatasetProgressUi(12, target = 1000)))
        compose.onNodeWithText("12 / 1000 сповіщень зібрано").assertIsDisplayed()
    }

    @Test
    fun showsTodayCountersAndTrainingProgressFromStub() {
        show(HomeUiState(keptToday = 7, removedToday = 3, snoozedToday = 1, progress = DatasetProgressUi(0)))
        compose.onNodeWithText("7").assertIsDisplayed()
        compose.onNodeWithText("3").assertIsDisplayed()
        compose.onNodeWithText("Лишено").assertIsDisplayed()
        compose.onNodeWithText("Прибрано").assertIsDisplayed()
        compose.onNodeWithText("Відкладено").assertIsDisplayed()
        compose.onNodeWithText("0 / 1000 сповіщень зібрано").assertIsDisplayed()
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
        show(HomeUiState(progress = DatasetProgressUi(1000)), onLabel = { clicked = true })
        compose.onNodeWithText("Розмітити").performClick()
        assertTrue(clicked)
    }

    @Test
    fun serverModeCardAndServerTextsAreHidden() {
        show(HomeUiState(progress = DatasetProgressUi(1000, labeled = true), aiAvailable = true))
        compose.onNodeWithTag("mode_card").assertDoesNotExist()
        compose.onNodeWithText("сервер", substring = true, ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun modelCardSaysNotImportedByDefault() {
        show(HomeUiState())
        compose.onNodeWithText("Модель не імпортована").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun modelCardShowsTheActiveVersion() {
        show(HomeUiState(model = active))
        compose.onNodeWithText("Модель активна · 2026-12-10").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun modelCardSaysWhenTheImportedModelIsSwitchedOff() {
        show(HomeUiState(model = active.copy(useModel = false)))
        compose.onNodeWithText("Модель вимкнена · 2026-12-10").performScrollTo().assertIsDisplayed()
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
