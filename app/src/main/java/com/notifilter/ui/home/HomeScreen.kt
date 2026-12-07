package com.notifilter.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.notifilter.R
import com.notifilter.data.repo.JournalSource
import kotlinx.coroutines.launch
import com.notifilter.data.JournalEntry
import com.notifilter.classify.Action
import com.notifilter.ui.common.ScreenScaffold
import com.notifilter.ui.common.SectionCard
import com.notifilter.ui.common.SwitchRow
import com.notifilter.ui.common.listenerSettingsIntent
import com.notifilter.ui.common.rememberSystemAccess
import com.notifilter.ui.common.startSafely
import com.notifilter.ui.state.DatasetProgressSource
import com.notifilter.ui.state.DatasetProgressUi
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.Clock
import java.time.Instant
import javax.inject.Inject

data class HomeUiState(
    val removedToday: Int = 0,
    val snoozedToday: Int = 0,
    val progress: DatasetProgressUi = DatasetProgressUi(0),
    val recentRemoved: List<JournalEntry> = emptyList(),
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val journal: JournalSource,
    progress: DatasetProgressSource,
    private val clock: Clock,
) : ViewModel() {
    fun restore(id: Long) {
        viewModelScope.launch { journal.restore(id) }
    }

    fun markImportant(id: Long) {
        viewModelScope.launch { journal.markImportant(id) }
    }

    val state: StateFlow<HomeUiState> = combine(journal.observe(), progress.observe()) { entries, prog ->
        val dayStart = Instant.now(clock).atZone(clock.zone).toLocalDate().atStartOfDay(clock.zone).toInstant().toEpochMilli()
        val today = entries.filter { it.postedAt >= dayStart }
        HomeUiState(
            removedToday = today.count { it.action == Action.REMOVE },
            snoozedToday = today.count { it.action == Action.SNOOZE },
            progress = prog,
            recentRemoved = entries.filter { it.action == Action.REMOVE }.take(RECENT_LIMIT),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    private companion object {
        const val RECENT_LIMIT = 5
    }
}

@Composable
fun HomeRoute(onLabel: () -> Unit, viewModel: HomeViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val access by rememberSystemAccess()
    val context = LocalContext.current
    HomeScreen(
        state = state,
        listenerAccess = access.listenerAccess,
        onFixAccess = { context.startSafely(listenerSettingsIntent()) },
        onLabel = onLabel,
        onRestore = viewModel::restore,
        onWasImportant = viewModel::markImportant,
    )
}

@Composable
fun HomeScreen(
    state: HomeUiState,
    listenerAccess: Boolean,
    onFixAccess: () -> Unit,
    onLabel: () -> Unit,
    onRestore: (Long) -> Unit = {},
    onWasImportant: (Long) -> Unit = {},
) {
    ScreenScaffold(stringResource(R.string.title_home)) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!listenerAccess) AccessBanner(onFixAccess)

            // The pipeline has no on/off switch yet (see .agents/frontend/requests): shown as on, not changeable.
            SectionCard(stringResource(R.string.home_filter_enabled)) {
                SwitchRow(
                    title = stringResource(R.string.home_filter_enabled),
                    checked = true,
                    onCheckedChange = null,
                )
            }

            SectionCard(stringResource(R.string.home_today)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Counter(stringResource(R.string.home_kept), "—")
                    Counter(stringResource(R.string.home_removed), state.removedToday.toString())
                    Counter(stringResource(R.string.home_snoozed), state.snoozedToday.toString())
                }
            }

            TrainingCard(state.progress, onLabel)

            SectionCard(stringResource(R.string.home_mode_title)) {
                Text(stringResource(R.string.home_mode_rules), style = MaterialTheme.typography.bodyLarge)
                SwitchRow(
                    title = stringResource(R.string.home_mode_rules_ai),
                    checked = false,
                    onCheckedChange = null,
                    description = stringResource(R.string.home_mode_ai_hint),
                )
            }

            SectionCard(stringResource(R.string.home_recent_title)) {
                if (state.recentRemoved.isEmpty()) {
                    Text(stringResource(R.string.home_recent_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                state.recentRemoved.forEach { RecentRow(it, onRestore, onWasImportant) }
            }
        }
    }
}

@Composable
private fun AccessBanner(onFix: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.testTag("access_banner")) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.home_access_lost), Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
            Button(onClick = onFix) { Text(stringResource(R.string.home_access_fix)) }
        }
    }
}

@Composable
private fun Counter(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineMedium)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TrainingCard(progress: DatasetProgressUi, onLabel: () -> Unit) {
    SectionCard(stringResource(R.string.home_training_title), Modifier.testTag("training_card")) {
        Text(stringResource(R.string.home_training_progress, minOf(progress.uniqueCount, progress.target), progress.target))
        LinearProgressIndicator(
            progress = { (progress.uniqueCount.toFloat() / progress.target).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (progress.labeled) {
            Text(stringResource(R.string.home_training_after), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (progress.ready) {
            Button(onClick = onLabel) { Text(stringResource(R.string.action_label)) }
        }
    }
}

@Composable
private fun RecentRow(entry: JournalEntry, onRestore: (Long) -> Unit, onWasImportant: (Long) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(entry.appLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(entry.title, style = MaterialTheme.typography.bodyLarge)
        Text(entry.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onRestore(entry.id) }) { Text(stringResource(R.string.action_restore)) }
            OutlinedButton(onClick = { onWasImportant(entry.id) }) { Text(stringResource(R.string.action_was_important)) }
        }
    }
}
