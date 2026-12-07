package com.notifilter.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.notifilter.data.remote.ServerSettings
import com.notifilter.data.remote.ServerStatus
import com.notifilter.ui.settings.CheckOutcome
import com.notifilter.ui.settings.ServerBlock
import com.notifilter.ui.settings.ServerUiState
import com.notifilter.ui.theme.NotiFilterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ServerBlockTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(
        state: ServerUiState,
        onCheck: () -> Unit = {},
        onEnabled: (Boolean) -> Unit = {},
        onToken: (String) -> Unit = {},
    ) = compose.setContent {
        NotiFilterTheme { ServerBlock(state, onCheck = onCheck, onEnabled = onEnabled, onToken = onToken) }
    }

    private val verifiedUntrained = ServerSettings(
        serverUrl = "https://server.example.com", hasToken = true,
        status = ServerStatus(connectionVerified = true, serverVersion = "1.0.0", modelTrained = false),
    )
    private val verifiedTrained = verifiedUntrained.copy(
        status = ServerStatus(
            connectionVerified = true, serverVersion = "1.0.0", modelTrained = true, modelVersion = "2026-12-06",
            recallImportant = 0.98, precisionNoise = 0.93,
        ),
    )

    @Test
    fun freshInstallIsNotConnectedAndModelSwitchIsDisabled() {
        show(ServerUiState())
        compose.onNodeWithTag("server_status").assertTextContains("Сервер не підключено")
        compose.onNodeWithTag("server_use_model").assertIsNotEnabled()
        compose.onNodeWithTag("server_use_model").assertIsOff()
    }

    @Test
    fun verifiedButUntrainedKeepsSwitchDisabled() {
        show(ServerUiState(verifiedUntrained))
        compose.onNodeWithTag("server_status").assertTextContains("модель не навчена", substring = true)
        compose.onNodeWithTag("server_use_model").assertIsNotEnabled()
    }

    @Test
    fun trainedModelEnablesSwitchAndShowsMetrics() {
        var enabled: Boolean? = null
        show(ServerUiState(verifiedTrained), onEnabled = { enabled = it })
        compose.onNodeWithTag("server_status").assertTextContains("recall 0.98", substring = true)
        compose.onNodeWithTag("server_use_model").assertIsEnabled().performClick()
        assertEquals(true, enabled)
    }

    @Test
    fun enabledSwitchShowsOn() {
        show(ServerUiState(verifiedTrained.copy(serverEnabled = true)))
        compose.onNodeWithTag("server_use_model").assertIsOn()
    }

    @Test
    fun checkAsksForConfirmationOnceThenCalls() {
        var checks = 0
        show(ServerUiState(verifiedUntrained), onCheck = { checks++ })
        compose.onNodeWithTag("server_check").performClick()
        compose.onNodeWithTag("server_warning_ok").assertIsDisplayed()
        assertEquals(0, checks)
        compose.onNodeWithTag("server_warning_ok").performClick()
        assertEquals(1, checks)
        compose.onNodeWithTag("server_check").performClick()
        assertEquals(2, checks)
    }

    @Test
    fun checkingDisablesTheButton() {
        show(ServerUiState(verifiedUntrained, checking = true))
        compose.onNodeWithTag("server_check").assertIsNotEnabled()
        compose.onNodeWithTag("server_status").assertTextContains("Перевірка", substring = true)
    }

    @Test
    fun failureAndUnauthorizedAreShown() {
        show(ServerUiState(ServerSettings(serverUrl = "x", hasToken = true), outcome = CheckOutcome.UNAUTHORIZED))
        compose.onNodeWithTag("server_status").assertTextContains("відхилив токен", substring = true)
    }

    @Test
    fun savedTokenIsNeverShownAndCanBeCleared() {
        show(ServerUiState(verifiedUntrained))
        compose.onNodeWithText("Токен збережено в зашифрованому вигляді").assertIsDisplayed()
        compose.onNodeWithTag("server_token_clear").assertIsDisplayed()
    }

    @Test
    fun plainHttpUrlOutsideTailscaleShowsTheHint() {
        show(ServerUiState())
        compose.onNodeWithTag("server_url_hint", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("server_url").performTextInput("http://192.168.1.10:8080")
        compose.onNodeWithTag("server_url_hint", useUnmergedTree = true)
            .assertTextContains("http://<machine>.<tailnet>.ts.net:8080", substring = true)
        compose.onNodeWithTag("server_url").performTextReplacement("http://pc.tail1234.ts.net:8080")
        compose.onNodeWithTag("server_url_hint", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun fakeModelToggleLivesOnTheDebugScreen() {
        show(ServerUiState())
        compose.onNodeWithTag("server_debug_fake").assertDoesNotExist()
    }

    @Test
    fun tokenIsSavedOnceOnSaveNotPerKeystroke() {
        val saved = mutableListOf<String>()
        show(ServerUiState(), onToken = { saved += it })
        compose.onNodeWithTag("server_token_save").assertIsNotEnabled()
        compose.onNodeWithTag("server_token").performTextInput("abc")
        assertEquals(emptyList<String>(), saved)
        compose.onNodeWithTag("server_token_save").assertIsEnabled().performClick()
        assertEquals(listOf("abc"), saved)
        compose.onNodeWithTag("server_token_save").assertIsNotEnabled()
    }
}
