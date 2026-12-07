package com.notifilter.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.notifilter.dataset.DatasetRow
import com.notifilter.dataset.ExportOptions
import com.notifilter.ui.dataset.ExportScreen
import com.notifilter.ui.dataset.ExportUiState
import com.notifilter.ui.theme.NotiFilterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ExportScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val row = DatasetRow(
        id = "r1", app = "com.example.shop", appLabel = "Shop", category = null, channel = null, title = "Знижки",
        text = "Тільки сьогодні", postedAt = 0L, label = 0, labelSource = "manual", weight = 1.0, duplicates = 1,
        ruleDecision = "REMOVE",
    )

    private val saves = mutableListOf<String>()

    private fun show(initial: ExportUiState) {
        val state = mutableStateOf(initial)
        compose.setContent {
            NotiFilterTheme {
                ExportScreen(
                    state = state.value,
                    onBack = {},
                    onOptions = { state.value = state.value.copy(options = it) },
                    onSave = { saves += "save" },
                    onShare = { saves += "share" },
                )
            }
        }
    }

    @Test
    fun defaultsAreManualOnlyWithoutSensitiveAndUnsafe() {
        show(ExportUiState(count = 1, preview = listOf(row), fileName = "notifilter_dataset_20260101_1200.jsonl"))
        compose.onNodeWithTag("opt_manual").assertIsOn()
        compose.onNodeWithTag("opt_sensitive").assertIsOff()
        compose.onNodeWithTag("opt_unsafe").assertIsOff()
        compose.onAllNodesWithTag("warn_sensitive").assertCountEquals(0)
        compose.onAllNodesWithTag("warn_unsafe").assertCountEquals(0)
    }

    @Test
    fun enablingSensitiveAndUnsafeShowsWarnings() {
        show(ExportUiState(count = 1, preview = listOf(row)))
        compose.onNodeWithTag("opt_sensitive").performClick()
        compose.onNodeWithTag("warn_sensitive").assertIsDisplayed()
        compose.onNodeWithTag("opt_unsafe").performClick()
        compose.onNodeWithTag("warn_unsafe").assertIsDisplayed()
    }

    @Test
    fun showsPreviewRowsAndFileName() {
        show(ExportUiState(count = 1, preview = listOf(row), fileName = "notifilter_dataset_20260101_1200.jsonl"))
        compose.onNodeWithText("Рядків у файлі: 1").assertIsDisplayed()
        compose.onNodeWithText("Shop · шум: Знижки — Тільки сьогодні").assertIsDisplayed()
        compose.onNodeWithText("notifilter_dataset_20260101_1200.jsonl").assertIsDisplayed()
    }

    @Test
    fun saveAndShareAreDisabledWhenNothingToExport() {
        show(ExportUiState(count = 0))
        compose.onNodeWithTag("btn_save").assertIsNotEnabled()
        compose.onNodeWithTag("btn_share").assertIsNotEnabled()
        compose.onNodeWithText("За цими опціями записів немає.").assertIsDisplayed()
    }

    @Test
    fun saveAndShareButtonsCallBack() {
        show(ExportUiState(count = 1, preview = listOf(row)))
        compose.onNodeWithTag("btn_save").performClick()
        compose.onNodeWithTag("btn_share").performClick()
        assertEquals(listOf("save", "share"), saves)
    }

    @Test
    fun exportOptionsDefaultsMatchSpec() {
        assertEquals(ExportOptions(manualOnly = true, includeSensitive = false, includeUnsafe = false), ExportUiState().options)
    }
}
