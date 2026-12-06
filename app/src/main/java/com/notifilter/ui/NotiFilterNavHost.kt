package com.notifilter.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.notifilter.R

/** Top-level destinations. Real screens replace the placeholders in plan step 5. */
enum class Route(val path: String, @StringRes val title: Int) {
    Onboarding("onboarding", R.string.title_onboarding),
    Home("home", R.string.title_home),
    Journal("journal", R.string.title_journal),
    Rules("rules", R.string.title_rules),
    Dataset("dataset", R.string.title_dataset),
    Settings("settings", R.string.title_settings),
}

@Composable
fun NotiFilterNavHost(startDestination: Route = Route.Home) {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = startDestination.path) {
        Route.entries.forEach { route ->
            composable(route.path) { PlaceholderScreen(route.title) }
        }
    }
}

@Composable
private fun PlaceholderScreen(@StringRes title: Int) {
    Scaffold { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            Text(stringResource(title), style = MaterialTheme.typography.headlineMedium)
        }
    }
}
