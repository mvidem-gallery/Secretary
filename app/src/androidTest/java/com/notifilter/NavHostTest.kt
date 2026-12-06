package com.notifilter

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.notifilter.ui.NotiFilterNavHost
import com.notifilter.ui.theme.NotiFilterTheme
import org.junit.Rule
import org.junit.Test

class NavHostTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun navHostShowsHomePlaceholder() {
        compose.setContent { NotiFilterTheme { NotiFilterNavHost() } }
        compose.onNodeWithText("Головна").assertIsDisplayed()
    }
}
