package com.notifilter.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.notifilter.ui.dataset.DatasetScreen
import com.notifilter.ui.dataset.DatasetUiState
import com.notifilter.ui.theme.NotiFilterTheme
import org.junit.Rule
import org.junit.Test

class DatasetScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun serverSyncBlockIsHidden() {
        compose.setContent {
            NotiFilterTheme {
                DatasetScreen(
                    DatasetUiState(), onBack = {}, onLabel = {}, onBrowse = {}, onExport = {},
                    onServerSettings = {}, onClear = {},
                )
            }
        }
        compose.onNodeWithTag("dataset_stats").assertExists()
        compose.onNodeWithTag("dataset_sync").assertDoesNotExist()
        compose.onNodeWithText("сервер", substring = true, ignoreCase = true).assertDoesNotExist()
    }
}
