package com.notifilter.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.notifilter.ui.common.SystemAccessState
import com.notifilter.ui.onboarding.OnboardingScreen
import com.notifilter.ui.state.FilterProfile
import com.notifilter.ui.theme.NotiFilterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class OnboardingScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(
        access: SystemAccessState,
        initialStep: Int = 1,
        onFinish: (FilterProfile) -> Unit = {},
    ) = compose.setContent {
        NotiFilterTheme {
            OnboardingScreen(
                access = access,
                onOpenListenerSettings = {},
                onRequestNotifications = {},
                onRequestContacts = {},
                onRequestBattery = {},
                onFinish = onFinish,
                initialStep = initialStep,
            )
        }
    }

    @Test
    fun firstStepExplainsTheApp() {
        show(SystemAccessState())
        compose.onNodeWithText("Крок 1 з 4").assertIsDisplayed()
        compose.onNodeWithText("Менше шуму, жодних втрат").assertIsDisplayed()
    }

    @Test
    fun listenerStepBlocksNextUntilAccessGranted() {
        show(SystemAccessState(listenerAccess = false), initialStep = 2)
        compose.onNodeWithText("Далі").assertIsNotEnabled()
    }

    @Test
    fun listenerStepAllowsNextWhenAccessGranted() {
        show(SystemAccessState(listenerAccess = true), initialStep = 2)
        compose.onNodeWithText("Доступ надано").assertIsDisplayed()
        compose.onNodeWithText("Далі").assertIsEnabled()
    }

    @Test
    fun finishReturnsChosenProfile() {
        var chosen: FilterProfile? = null
        show(SystemAccessState(listenerAccess = true), initialStep = 4, onFinish = { chosen = it })
        compose.onNodeWithText("Лише месенджери").performClick()
        compose.onNodeWithText("Завершити").performClick()
        assertEquals(FilterProfile.MESSENGERS_ONLY, chosen)
    }

    @Test
    fun balancedProfileIsTheDefault() {
        var chosen: FilterProfile? = null
        show(SystemAccessState(listenerAccess = true), initialStep = 4, onFinish = { chosen = it })
        compose.onNodeWithText("Завершити").performClick()
        assertEquals(FilterProfile.BALANCED, chosen)
    }
}
