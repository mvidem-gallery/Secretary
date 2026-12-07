package com.notifilter.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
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
    fun buttonsCallBackAndFakeModelToggleIsHere() {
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
        compose.onNodeWithTag("server_debug_fake").assertIsOn()
    }

    @Test
    fun showsResults() {
        compose.setContent {
            NotiFilterTheme {
                DebugScreen(last = DebugMessage.Counter(CounterResult(CounterStatus.DONE, 0, 349, 349)), useFakeModel = false)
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
        compose.onNodeWithText("Samsung: сон застосунків").assertIsDisplayed()
        compose.onNodeWithTag("open_debug").performClick()
        assertEquals(true, opened)
    }
}
