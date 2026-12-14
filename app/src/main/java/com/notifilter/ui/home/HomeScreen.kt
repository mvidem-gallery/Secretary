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
import androidx.compose.material3.FilterChip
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
import com.notifilter.data.remote.ServerSettingsSource
import com.notifilter.data.repo.DailyCounters
import com.notifilter.data.repo.JournalSource
import com.notifilter.data.repo.RulesSource
import kotlinx.coroutines.launch
import com.notifilter.data.JournalEntry
import com.notifilter.classify.Action
import com.notifilter.ui.common.SHOW_SERVER_UI
import com.notifilter.ui.common.ScreenScaffold
import com.notifilter.ui.common.SectionCard
import com.notifilter.ui.common.SwitchRow
import com.notifilter.ui.common.listenerSettingsIntent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.notifilter.service.reliability.NotificationAccessChecker
import kotlinx.coroutines.flow.MutableStateFlow
import com.notifilter.ui.common.startSafely
import androidx.compose.ui.tooling.preview.Preview
import com.notifilter.ui.model.ModelController
import com.notifilter.ui.model.ModelUiState
import com.notifilter.ui.theme.NotiFilterTheme
import com.notifilter.ui.state.DatasetProgressSource
import com.notifilter.ui.state.DatasetProgressUi
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class HomeUiState(
    val filterEnabled: Boolean = true,
    val keptToday: Int = 0,
    val removedToday: Int = 0,
    val snoozedToday: Int = 0,
    val progress: DatasetProgressUi = DatasetProgressUi(0),
    val recentRemoved: List<JournalEntry> = emptyList(),
    /** "Використовувати модель" is on: the mode card shows "Правила + ШІ". */
    val aiEnabled: Boolean = false,
    /** The model may be switched on (connection verified and trained); otherwise the card shows the hint. */
    val aiAvailable: Boolean = false,
    /** The on-device model, for the model card. */
    val model: ModelUiState = ModelUiState.None,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val journal: JournalSource,
    progress: DatasetProgressSource,
    private val server: ServerSettingsSource,
    private val accessChecker: NotificationAccessChecker,
    private val rules: RulesSource,
    counters: DailyCounters,
    model: ModelController,
) : ViewModel() {
    private val _listenerAccess = MutableStateFlow(true)

    /** Whether notification access is on; re-checked by [refreshAccess] each time Home starts or resumes. */
    val listenerAccess: StateFlow<Boolean> = _listenerAccess

    fun refreshAccess() {
        _listenerAccess.value = accessChecker.isEnabled()
    }

    fun setFilterEnabled(enabled: Boolean) {
        viewModelScope.launch { rules.setFilterEnabled(enabled) }
    }

    fun setAi(enabled: Boolean) {
        viewModelScope.launch { server.setServerEnabled(enabled) }
    }

    fun restore(id: Long) {
        viewModelScope.launch { journal.restore(id) }
    }

    fun markImportant(id: Long) {
        viewModelScope.launch { journal.markImportant(id) }
    }

    val state: StateFlow<HomeUiState> = combine(
        journal.observe(),
        progress.observe(),
        server.observe(),
        rules.observeSettings(),
        counters.observeToday(),
    ) { entries, prog, srv, settings, day ->
        HomeUiState(
            filterEnabled = settings.filterEnabled,
            keptToday = day.kept,
            removedToday = day.removed,
            snoozedToday = day.snoozed,
            progress = prog,
            recentRemoved = entries.filter { it.action == Action.REMOVE }.take(RECENT_LIMIT),
            aiEnabled = srv.serverEnabled,
            aiAvailable = srv.canEnable,
        )
    }.combine(model.state) { ui, m -> ui.copy(model = m) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    private companion object {
        const val RECENT_LIMIT = 5
    }
}

@Composable
fun HomeRoute(onLabel: () -> Unit, viewModel: HomeViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listenerAccess by viewModel.listenerAccess.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshAccess() }
    val context = LocalContext.current
    HomeScreen(
        state = state,
        listenerAccess = listenerAccess,
        onFixAccess = { context.startSafely(listenerSettingsIntent()) },
        onLabel = onLabel,
        onRestore = viewModel::restore,
        onWasImportant = viewModel::markImportant,
        onSetAi = viewModel::setAi,
        onSetFilterEnabled = viewModel::setFilterEnabled,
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
    onSetAi: (Boolean) -> Unit = {},
    onSetFilterEnabled: (Boolean) -> Unit = {},
) {
    ScreenScaffold(stringResource(R.string.title_home)) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!listenerAccess) AccessBanner(onFixAccess)

            val filterTitle = if (state.filterEnabled) R.string.home_filter_title else R.string.home_filter_off_title
            SectionCard(stringResource(filterTitle)) {
                SwitchRow(
                    title = stringResource(R.string.home_filter_switch),
                    checked = state.filterEnabled,
                    onCheckedChange = onSetFilterEnabled,
                    description = if (state.filterEnabled) null else stringResource(R.string.home_filter_off_hint),
                    switchModifier = Modifier.testTag("filter_switch"),
                )
            }

            SectionCard(stringResource(R.string.home_today)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Counter(stringResource(R.string.home_kept), state.keptToday.toString())
                    Counter(stringResource(R.string.home_removed), state.removedToday.toString())
                    Counter(stringResource(R.string.home_snoozed), state.snoozedToday.toString())
                }
            }

            TrainingCard(state.progress, onLabel)

            if (SHOW_SERVER_UI) ModeCard(state, onSetAi)

            ModelCard(state.model)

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
private fun ModelCard(model: ModelUiState) {
    SectionCard(stringResource(R.string.home_model_title), Modifier.testTag("model_card")) {
        Text(
            when (model) {
                is ModelUiState.Active -> stringResource(
                    if (model.useModel) R.string.home_model_active else R.string.home_model_off,
                    model.version,
                )
                ModelUiState.Importing -> stringResource(R.string.model_importing)
                ModelUiState.None, is ModelUiState.Error -> stringResource(R.string.model_none)
            },
        )
    }
}

@Preview(name = "Model card states")
@Composable
private fun ModelCardPreview() {
    NotiFilterTheme {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val active = ModelUiState.Active("2026-12-10", "10.12.2026", recall = 0.98, threshold = 0.12f, useModel = true)
            listOf(ModelUiState.None, ModelUiState.Importing, active, active.copy(useModel = false), ModelUiState.Error(""))
                .forEach { ModelCard(it) }
        }
    }
}

/** The server-backed mode switch; hidden behind [SHOW_SERVER_UI]. */
@Composable
private fun ModeCard(state: HomeUiState, onSetAi: (Boolean) -> Unit) {
    SectionCard(stringResource(R.string.home_mode_title), Modifier.testTag("mode_card")) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !state.aiEnabled,
                onClick = { onSetAi(false) },
                label = { Text(stringResource(R.string.home_mode_rules)) },
                modifier = Modifier.testTag("mode_rules"),
            )
            FilterChip(
                selected = state.aiEnabled,
                onClick = { onSetAi(true) },
                enabled = state.aiEnabled || state.aiAvailable,
                label = { Text(stringResource(R.string.home_mode_rules_ai)) },
                modifier = Modifier.testTag("mode_rules_ai"),
            )
        }
        Text(
            stringResource(if (state.aiEnabled) R.string.home_mode_ai_on else R.string.home_mode_ai_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("mode_hint"),
        )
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
            val after = if (SHOW_SERVER_UI) R.string.home_training_after else R.string.home_training_done
            Text(stringResource(after), color = MaterialTheme.colorScheme.onSurfaceVariant)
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
