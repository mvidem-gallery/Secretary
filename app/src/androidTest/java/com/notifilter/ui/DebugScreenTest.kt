package com.notifilter.ui

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.notifilter.dataset.debug.CounterResult
import com.notifilter.dataset.debug.CounterStatus
import com.notifilter.ui.settings.DebugMessage
import com.notifilter.ui.settings.DebugScreen
import com.notifilter.ui.settings.SettingsScreen
import com.notifilter.ui.settings.SettingsUiState
import com.notifilter.service.reliability.DeviceHint
import com.notifilter.ui.theme.NotiFilterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DebugScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun buttonsCallBackAndTheFakeModelToggleIsHidden() {
        val calls = mutableListOf<String>()
        compose.setContent {
            NotiFilterTheme {
                DebugScreen(
                    last = null, useFakeModel = true,
                    onPost = { calls += "post" }, onCounter = { calls += "counter" }, onRemove = { calls += "remove" },
                )
            }
        }
        compose.onNodeWithTag("debug_post").performClick()
        compose.onNodeWithTag("debug_counter").performClick()
        compose.onNodeWithTag("debug_remove").performClick()
        assertEquals(listOf("post", "counter", "remove"), calls)
        compose.onNodeWithTag("server_debug_fake").assertDoesNotExist()
    }

    @Test
    fun showsResults() {
        compose.setContent {
            NotiFilterTheme {
                DebugScreen(last = DebugMessage.Counter(CounterResult(CounterStatus.DONE, 0, 999, 999)), useFakeModel = false)
            }
        }
        compose.onNodeWithTag("debug_message").assertIsDisplayed()
    }

    @Test
    fun settingsShowsDeviceHintAndDebugEntry() {
        var opened = false
        compose.setContent {
            NotiFilterTheme {
                SettingsScreen(
                    state = SettingsUiState(), listenerAccess = true, batteryUnrestricted = true,
                    deviceHint = DeviceHint("Samsung", "Samsung: сон застосунків", "Вимкніть оптимізацію батареї"),
                    onOpenDebug = { opened = true },
                    onOpenListener = {}, onOpenBattery = {}, onOpenDataset = {},
                )
            }
        }
        compose.onNodeWithText("Samsung: сон застосунків").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("open_debug").performScrollTo().performClick()
        assertEquals(true, opened)
    }

    @Test
    fun settingsOpensTheModelScreenAndShowsNoServerSettings() {
        var opened = false
        compose.setContent {
            NotiFilterTheme {
                SettingsScreen(
                    state = SettingsUiState(), listenerAccess = true, batteryUnrestricted = true, deviceHint = null,
                    onOpenListener = {}, onOpenBattery = {}, onOpenDataset = {},
                    onOpenModel = { opened = true },
                    serverBlock = { Text("server-block") },
                )
            }
        }
        compose.onNodeWithText("server-block").assertDoesNotExist()
        compose.onNodeWithText("сервер", substring = true, ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithTag("open_model").performScrollTo().performClick()
        assertEquals(true, opened)
    }

    @Test
    fun counterButtonIsOneBelowTheTarget() {
        compose.setContent { NotiFilterTheme { DebugScreen(last = null, useFakeModel = false, target = 1000) } }
        // Both the card title and its button name the number, so look at the button itself.
        compose.onNodeWithTag("debug_counter").assertTextContains("Встановити лічильник 999")
    }
}
