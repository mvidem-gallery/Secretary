package com.notifilter.ui

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.notifilter.ui.model.ModelSettingsScreen
import com.notifilter.ui.model.ModelUiState
import com.notifilter.ui.theme.NotiFilterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ModelSettingsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private val active = ModelUiState.Active(
        version = "2026-12-10", trainedAt = "10.12.2026", recall = 0.98, threshold = 0.12f, useModel = true,
    )

    private fun show(state: ModelUiState) = compose.setContent {
        NotiFilterTheme {
            ModelSettingsScreen(
                state = state,
                onImport = { calls += "import" },
                onDelete = { calls += "delete" },
                onUseModelChange = { calls += "use:$it" },
                onThresholdChange = { calls += "threshold:%.2f".format(java.util.Locale.ROOT, it) },
            )
        }
    }

    @Test
    fun noModelOffersImportOnly() {
        show(ModelUiState.None)
        compose.onNodeWithText("Модель не імпортована").assertIsDisplayed()
        compose.onNodeWithTag("model_delete").assertDoesNotExist()
        compose.onNodeWithTag("model_import").performClick()
        assertEquals(listOf("import"), calls)
    }

    @Test
    fun importingShowsProgressAndNoButtons() {
        show(ModelUiState.Importing)
        compose.onNodeWithText("Імпортуємо модель…").assertIsDisplayed()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.onNodeWithTag("model_import").assertDoesNotExist()
        compose.onNodeWithTag("model_delete").assertDoesNotExist()
    }

    @Test
    fun activeModelShowsItsDetails() {
        show(active)
        compose.onNodeWithText("2026-12-10").assertIsDisplayed()
        compose.onNodeWithText("10.12.2026").assertIsDisplayed()
        compose.onNodeWithTag("model_recall").assertExists()
        compose.onNodeWithText("0.98").assertExists()
        compose.onNodeWithTag("model_use").assertIsOn()
        // The screen formats in the device locale, which may use a decimal comma.
        compose.onNodeWithText("Поріг прибирання: ${"%.2f".format(0.12f)}").assertExists()
    }

    @Test
    fun thresholdHintSaysThatHigherRemovesMore() {
        show(active)
        compose.onNodeWithText("Що вищий поріг, то більше сповіщень модель прибирає").assertExists()
    }

    @Test
    fun aFailedReimportIsShownNextToTheInstalledModel() {
        show(active.copy(error = "Файл пошкоджений"))
        compose.onNodeWithText("Файл пошкоджений").assertIsDisplayed()
        compose.onNodeWithText("2026-12-10").assertIsDisplayed()
        compose.onNodeWithTag("model_delete").assertExists()
    }

    @Test
    fun unknownRecallIsNotShown() {
        show(active.copy(recall = null))
        compose.onNodeWithTag("model_recall").assertDoesNotExist()
    }

    @Test
    fun switchReportsTheNewValue() {
        show(active)
        compose.onNodeWithTag("model_use").performScrollTo().performClick()
        assertEquals(listOf("use:false"), calls)
    }

    @Test
    fun sliderReportsTheThresholdItWasMovedTo() {
        show(active)
        compose.onNodeWithTag("model_threshold").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(0.25f) }
        compose.waitForIdle()
        assertEquals(listOf("threshold:0.25"), calls)
    }

    @Test
    fun deleteAsksForConfirmationFirst() {
        show(active)
        compose.onNodeWithTag("model_delete").performScrollTo().performClick()
        assertEquals(emptyList<String>(), calls)
        compose.onNodeWithTag("model_delete_confirm").performClick()
        assertEquals(listOf("delete"), calls)
    }

    @Test
    fun errorShowsTheMessageAndOffersImportAgain() {
        show(ModelUiState.Error("Файл пошкоджений"))
        compose.onNodeWithText("Файл пошкоджений").assertIsDisplayed()
        compose.onNodeWithTag("model_import").performClick()
        assertEquals(listOf("import"), calls)
    }
}
