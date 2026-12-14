package com.notifilter.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navDeepLink
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.notifilter.R
import com.notifilter.ui.dataset.DatasetRoute
import com.notifilter.ui.dataset.ExportRoute
import com.notifilter.ui.dataset.RecordsRoute
import com.notifilter.ui.labeling.LabelingRoute
import com.notifilter.ui.home.HomeRoute
import com.notifilter.ui.journal.JournalRoute
import com.notifilter.ui.model.ModelSettingsRoute
import com.notifilter.ui.onboarding.OnboardingRoute
import com.notifilter.ui.rules.RulesRoute
import com.notifilter.ui.settings.AiSeesRoute
import com.notifilter.ui.settings.DebugRoute
import com.notifilter.ui.settings.SettingsRoute
import com.notifilter.ui.state.UiPrefs
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** Top-level destinations. */
enum class Route(val path: String, @StringRes val title: Int) {
    Onboarding("onboarding", R.string.title_onboarding),
    Home("home", R.string.title_home),
    Journal("journal", R.string.title_journal),
    Rules("rules", R.string.title_rules),
    Dataset("dataset", R.string.title_dataset),
    Settings("settings", R.string.title_settings),
    Labeling("labeling", R.string.title_labeling),
    Records("dataset/records", R.string.title_records),
    Export("dataset/export", R.string.title_export),
    AiSees("settings/ai-sees", R.string.title_ai_sees),
    Debug("settings/debug", R.string.title_debug),
    Model("settings/model", R.string.title_model),
}

/** Deep link of the milestone notification (spec 7.3). */
const val LABELING_DEEP_LINK = "notifilter://labeling"

private data class BottomItem(val route: Route, val icon: ImageVector, @StringRes val label: Int)

private val bottomItems = listOf(
    BottomItem(Route.Home, Icons.Filled.Home, R.string.nav_home),
    BottomItem(Route.Journal, Icons.Filled.History, R.string.nav_journal),
    BottomItem(Route.Rules, Icons.Filled.Tune, R.string.nav_rules),
    BottomItem(Route.Settings, Icons.Filled.Settings, R.string.nav_settings),
)

@HiltViewModel
class AppViewModel @Inject constructor(prefs: UiPrefs) : ViewModel() {
    /** Read once: the start destination must not flip while the user is inside onboarding. */
    val startRoute: Route = if (prefs.onboardingDone.value) Route.Home else Route.Onboarding
}

@Composable
fun NotiFilterNavHost(viewModel: AppViewModel = hiltViewModel()) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val current = backStack?.destination?.route
    val showBar = bottomItems.any { it.route.path == current }

    Scaffold(
        bottomBar = {
            if (showBar) {
                NavigationBar {
                    bottomItems.forEach { item ->
                        NavigationBarItem(
                            selected = current == item.route.path,
                            onClick = { navController.navigateTopLevel(item.route) },
                            icon = { Icon(item.icon, contentDescription = null) },
                            label = { Text(stringResource(item.label)) },
                        )
                    }
                }
            }
        },
    ) { outer ->
        NavHost(
            navController = navController,
            startDestination = viewModel.startRoute.path,
            modifier = Modifier.padding(outer).consumeWindowInsets(outer),
        ) {
            composable(Route.Onboarding.path) {
                OnboardingRoute(onFinished = {
                    navController.navigate(Route.Home.path) { popUpTo(Route.Onboarding.path) { inclusive = true } }
                })
            }
            composable(Route.Home.path) { HomeRoute(onLabel = { navController.navigate(Route.Labeling.path) }) }
            composable(Route.Journal.path) { JournalRoute() }
            composable(Route.Rules.path) { RulesRoute() }
            composable(Route.Settings.path) {
                SettingsRoute(
                    onOpenDataset = { navController.navigate(Route.Dataset.path) },
                    onOpenAiSees = { navController.navigate(Route.AiSees.path) },
                    onOpenDebug = { navController.navigate(Route.Debug.path) },
                    onOpenModel = { navController.navigate(Route.Model.path) },
                )
            }
            composable(Route.Model.path) { ModelSettingsRoute(onBack = { navController.popBackStack() }) }
            composable(Route.Debug.path) { DebugRoute(onBack = { navController.popBackStack() }) }
            composable(Route.AiSees.path) { AiSeesRoute(onBack = { navController.popBackStack() }) }
            composable(Route.Dataset.path) {
                DatasetRoute(
                    onBack = { navController.popBackStack() },
                    onLabel = { navController.navigate(Route.Labeling.path) },
                    onBrowse = { navController.navigate(Route.Records.path) },
                    onExport = { navController.navigate(Route.Export.path) },
                    onServerSettings = { navController.navigateTopLevel(Route.Settings) },
                )
            }
            composable(Route.Records.path) { RecordsRoute(onBack = { navController.popBackStack() }) }
            composable(Route.Export.path) { ExportRoute(onBack = { navController.popBackStack() }) }
            composable(
                Route.Labeling.path,
                deepLinks = listOf(navDeepLink { uriPattern = LABELING_DEEP_LINK }),
            ) {
                LabelingRoute(
                    onBack = { navController.popBackStack() },
                    onExport = { navController.navigate(Route.Export.path) },
                )
            }
        }
    }
}

private fun NavHostController.navigateTopLevel(route: Route) {
    navigate(route.path) {
        popUpTo(Route.Home.path) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
