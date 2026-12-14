package com.notifilter.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import com.notifilter.dataset.LabelingCard
import com.notifilter.dataset.LabelingState
import com.notifilter.ui.labeling.LabelingScreen
import com.notifilter.ui.theme.NotiFilterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LabelingScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val card = LabelingCard(
        id = "r1", packageName = "com.example.shop", appLabel = "Shop", title = "Знижки до 50%", text = "Тільки сьогодні",
        postedAt = 0L, ruleDecision = "REMOVE", ruleReason = "Слово \"знижк\"", doubtful = true,
    )
    private val state = LabelingState(
        current = card, remaining = 10, labeled = 124, target = 1000, important = 80, noise = 44, canUndo = false,
    )

    private val calls = mutableListOf<String>()

    private fun show(s: LabelingState) = compose.setContent {
        NotiFilterTheme {
            LabelingScreen(
                state = s,
                onLabel = { id, important -> calls += "label:$id:$important" },
                onSkip = { calls += "skip:$it" },
                onUndo = { calls += "undo" },
                onNextBatch = {},
                onExport = { calls += "export" },
                onBack = {},
            )
        }
    }

    @Test
    fun showsCardAndProgress() {
        show(state)
        compose.onNodeWithText("124 / 1000").assertIsDisplayed()
        compose.onNodeWithText("Shop").assertIsDisplayed()
        compose.onNodeWithText("Знижки до 50%").assertIsDisplayed()
    }

    @Test
    fun swipeRightLabelsImportant() {
        show(state)
        compose.onNodeWithTag("label_card").performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertEquals(listOf("label:r1:true"), calls)
    }

    @Test
    fun swipeLeftLabelsNoise() {
        show(state)
        compose.onNodeWithTag("label_card").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(listOf("label:r1:false"), calls)
    }

    @Test
    fun skipButtonSkipsTheCard() {
        show(state)
        compose.onNodeWithText("Пропустити").performClick()
        assertEquals(listOf("skip:r1"), calls)
    }

    @Test
    fun undoIsDisabledUntilSomethingWasLabeled() {
        show(state)
        compose.onNodeWithTag("btn_undo").assertIsNotEnabled()
    }

    @Test
    fun undoBringsBackTheLastLabeledCard() {
        // A tiny in-test queue: labeling moves to the next card and enables undo, undo restores the first one.
        val second = card.copy(id = "r2", title = "Код 1234")
        val current = mutableStateOf(state.copy(current = card))
        compose.setContent {
            NotiFilterTheme {
                LabelingScreen(
                    state = current.value,
                    onLabel = { _, _ -> current.value = state.copy(current = second, labeled = 125, canUndo = true) },
                    onSkip = {},
                    onUndo = { current.value = state.copy(current = card, labeled = 124, canUndo = false) },
                    onNextBatch = {},
                    onExport = {},
                    onBack = {},
                )
            }
        }
        compose.onNodeWithTag("label_card").performTouchInput { swipeRight() }
        compose.waitForIdle()
        compose.onNodeWithText("125 / 1000").assertIsDisplayed()
        compose.onNodeWithText("Код 1234").assertIsDisplayed()
        compose.onNodeWithTag("btn_undo").assertIsEnabled().performClick()
        compose.onNodeWithText("124 / 1000").assertIsDisplayed()
        compose.onNodeWithText("Знижки до 50%").assertIsDisplayed()
    }

    @Test
    fun finishedShowsStatsExportAndLaptopSteps() {
        show(state.copy(current = null, labeled = 1000))
        compose.onNodeWithText("Готово").assertIsDisplayed()
        compose.onNodeWithText("Важливо: 80 · Шум: 44").assertIsDisplayed()
        compose.onNodeWithText("1. Експортуйте датасет", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("export-mobile", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Налаштування > Модель", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("сервер", substring = true, ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText("Експортувати датасет").performScrollTo().performClick()
        assertEquals(listOf("export"), calls)
    }
}
