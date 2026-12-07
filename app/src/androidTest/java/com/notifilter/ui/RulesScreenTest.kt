package com.notifilter.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import com.notifilter.data.AppMode
import com.notifilter.ui.rules.AppRow
import com.notifilter.ui.rules.RulesScreen
import com.notifilter.ui.rules.RulesUiState
import com.notifilter.ui.theme.NotiFilterTheme
import org.junit.Rule
import org.junit.Test

class RulesScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(vararg apps: AppRow) = compose.setContent {
        NotiFilterTheme { RulesScreen(RulesUiState(apps = apps.toList()), contactsPermission = true) }
    }

    @Test
    fun saysWhatIsNeverRemoved() {
        show()
        compose.onNodeWithTag("never_removed_note").assertIsDisplayed()
    }

    @Test
    fun protectedAppInRemoveModeSaysItHasNoEffect() {
        show(AppRow("org.telegram.messenger", "Telegram", AppMode.REMOVE))
        compose.onNodeWithTag("protected_hint_org.telegram.messenger").assertIsDisplayed()
    }

    @Test
    fun noHintForOtherAppsOrOtherModes() {
        show(
            AppRow("com.example.shop", "Shop", AppMode.REMOVE),
            AppRow("com.viber.voip", "Viber", AppMode.AUTO),
        )
        compose.onAllNodesWithTag("protected_hint_com.example.shop").assertCountEquals(0)
        compose.onAllNodesWithTag("protected_hint_com.viber.voip").assertCountEquals(0)
    }
}
