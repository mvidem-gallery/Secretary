package com.notifilter.ui.rules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.notifilter.R
import com.notifilter.classify.RuleSettings
import com.notifilter.classify.RuleSettingsSource
import com.notifilter.data.AppMode
import com.notifilter.data.AppRule
import com.notifilter.data.AppRuleDao
import com.notifilter.data.AppStats
import com.notifilter.data.AppStatsDao
import com.notifilter.ui.common.ScreenScaffold
import com.notifilter.ui.common.SectionCard
import com.notifilter.ui.common.SwitchRow
import com.notifilter.ui.common.formatMinute
import com.notifilter.ui.common.rememberSystemAccess
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AppRow(val packageName: String, val label: String, val mode: AppMode)

data class RulesUiState(
    val apps: List<AppRow> = emptyList(),
    val query: String = "",
    val settings: RuleSettings = RuleSettings(emptyList(), emptyList()),
)

fun buildAppRows(stats: List<AppStats>, modes: Map<String, AppMode>, query: String): List<AppRow> {
    val q = query.trim().lowercase()
    return stats
        .filter { q.isEmpty() || it.appLabel.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
        .map { AppRow(it.packageName, it.appLabel, modes[it.packageName] ?: AppMode.AUTO) }
}

@HiltViewModel
class RulesViewModel @Inject constructor(
    statsDao: AppStatsDao,
    private val appRuleDao: AppRuleDao,
    private val settingsSource: RuleSettingsSource,
) : ViewModel() {
    private val query = MutableStateFlow("")
    private val modes = MutableStateFlow<Map<String, AppMode>>(emptyMap())
    private val settings = MutableStateFlow(RuleSettings(emptyList(), emptyList()))

    init {
        viewModelScope.launch {
            val loaded = settingsSource.load()
            settings.value = loaded
            modes.value = loaded.appModes
        }
    }

    val state: StateFlow<RulesUiState> =
        combine(statsDao.observeAll(), modes, query, settings) { stats, m, q, s ->
            RulesUiState(buildAppRows(stats, m, q), q, s)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RulesUiState())

    fun setQuery(value: String) = query.update { value }

    fun setMode(packageName: String, mode: AppMode) {
        modes.update { it + (packageName to mode) }
        viewModelScope.launch { appRuleDao.upsert(AppRule(packageName, mode)) }
    }
}

@Composable
fun RulesRoute(viewModel: RulesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val access by rememberSystemAccess()
    RulesScreen(state, access.contacts, viewModel::setQuery, viewModel::setMode)
}

@Composable
fun RulesScreen(
    state: RulesUiState,
    contactsPermission: Boolean,
    onQuery: (String) -> Unit,
    onMode: (String, AppMode) -> Unit,
) {
    ScreenScaffold(stringResource(R.string.title_rules)) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(stringResource(R.string.rules_apps)) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQuery,
                    label = { Text(stringResource(R.string.journal_search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.apps.isEmpty()) {
                    Text(stringResource(R.string.rules_apps_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                state.apps.forEach { app -> AppModeRow(app, onMode) }
            }
            SectionCard(stringResource(R.string.rules_keywords)) {
                // Editing keyword lists needs a Backend-owned writable store: chips are read-only for now.
                Text(stringResource(R.string.rules_green), style = MaterialTheme.typography.labelLarge)
                KeywordChips(state.settings.greenKeywords)
                Text(stringResource(R.string.rules_red), style = MaterialTheme.typography.labelLarge)
                KeywordChips(state.settings.redKeywords)
                OutlinedTextField(
                    value = "",
                    onValueChange = {},
                    enabled = false,
                    label = { Text(stringResource(R.string.rules_add_keyword)) },
                    supportingText = { Text(stringResource(R.string.unavailable_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SectionCard(stringResource(R.string.rules_contacts)) {
                when {
                    !contactsPermission -> Text(stringResource(R.string.rules_contacts_permission), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    state.settings.importantContacts.isEmpty() ->
                        Text(stringResource(R.string.rules_contacts_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> KeywordChips(state.settings.importantContacts.sorted())
                }
            }
            SectionCard(stringResource(R.string.rules_quiet)) {
                val quiet = state.settings.quietHours
                SwitchRow(stringResource(R.string.rules_quiet), checked = quiet.enabled, onCheckedChange = null)
                Text(
                    stringResource(R.string.rules_quiet_range, formatMinute(quiet.startMinute), formatMinute(quiet.endMinute)),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppModeRow(app: AppRow, onMode: (String, AppMode) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(app.label, style = MaterialTheme.typography.titleSmall)
        val options = listOf(
            AppMode.ALWAYS to R.string.mode_always,
            AppMode.AUTO to R.string.mode_auto,
            AppMode.REMOVE to R.string.mode_remove,
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, (mode, label) ->
                SegmentedButton(
                    selected = app.mode == mode,
                    onClick = { onMode(app.packageName, mode) },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                ) { Text(stringResource(label)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeywordChips(words: List<String>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        words.forEach { word ->
            // Removal is disabled until a writable keyword store exists.
            InputChip(
                selected = false,
                onClick = {},
                enabled = false,
                label = { Text(word) },
                trailingIcon = { Icon(Icons.Filled.Close, contentDescription = null) },
            )
        }
    }
}
