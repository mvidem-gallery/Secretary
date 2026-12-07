package com.notifilter.ui.rules

import android.app.TimePickerDialog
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.notifilter.classify.Action
import com.notifilter.classify.Decision
import com.notifilter.classify.DecisionSource
import com.notifilter.classify.NotificationInput
import com.notifilter.classify.ProtectedNotifications
import com.notifilter.classify.QuietHours
import com.notifilter.classify.RuleSettings
import com.notifilter.data.AppMode
import com.notifilter.data.repo.AppRuleItem
import com.notifilter.data.repo.KeywordGroup
import com.notifilter.data.repo.RulesSource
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

fun buildAppRows(items: List<AppRuleItem>, query: String): List<AppRow> {
    val q = query.trim().lowercase()
    return items
        .filter { q.isEmpty() || it.appLabel.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
        .map { AppRow(it.packageName, it.appLabel, it.mode) }
}

/**
 * True when the pipeline's guard keeps this app's notifications even in "remove" mode. Asks the guard itself with an
 * empty notification, so the screen cannot drift from its package lists.
 */
private fun isNeverRemoved(packageName: String): Boolean {
    val probe = NotificationInput(
        key = "", packageName = packageName, appLabel = "", title = "", text = "",
        category = null, channelId = null, postedAt = 0L, isFromContact = false,
    )
    val remove = Decision(Action.REMOVE, null, "", DecisionSource.RULE, true)
    return ProtectedNotifications.guard(probe, remove).action == Action.KEEP
}

/** Everything the rules screen can change; defaults keep previews and tests simple. */
data class RulesActions(
    val onQuery: (String) -> Unit = {},
    val onMode: (String, AppMode) -> Unit = { _, _ -> },
    val onAddKeyword: (KeywordGroup, String) -> Unit = { _, _ -> },
    val onRemoveKeyword: (KeywordGroup, String) -> Unit = { _, _ -> },
    val onResetKeywords: () -> Unit = {},
    val onAddContact: (String) -> Unit = {},
    val onRemoveContact: (String) -> Unit = {},
    val onQuietHours: (QuietHours) -> Unit = {},
)

@HiltViewModel
class RulesViewModel @Inject constructor(private val rules: RulesSource) : ViewModel() {
    private val query = MutableStateFlow("")

    val state: StateFlow<RulesUiState> =
        combine(rules.observeApps(), query, rules.observeSettings()) { apps, q, settings ->
            RulesUiState(buildAppRows(apps, q), q, settings)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RulesUiState())

    fun setQuery(value: String) = query.update { value }

    fun setMode(packageName: String, mode: AppMode) = run { rules.setAppMode(packageName, mode) }
    fun addKeyword(group: KeywordGroup, word: String) = run { rules.addKeyword(group, word) }
    fun removeKeyword(group: KeywordGroup, word: String) = run { rules.removeKeyword(group, word) }
    fun resetKeywords() = run { rules.resetKeywords() }
    fun addContact(name: String) = run { rules.addImportantContact(name) }
    fun removeContact(name: String) = run { rules.removeImportantContact(name) }
    fun setQuietHours(value: QuietHours) = run { rules.setQuietHours(value) }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}

@Composable
fun RulesRoute(viewModel: RulesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val access by rememberSystemAccess()
    RulesScreen(
        state,
        access.contacts,
        RulesActions(
            onQuery = viewModel::setQuery,
            onMode = viewModel::setMode,
            onAddKeyword = viewModel::addKeyword,
            onRemoveKeyword = viewModel::removeKeyword,
            onResetKeywords = viewModel::resetKeywords,
            onAddContact = viewModel::addContact,
            onRemoveContact = viewModel::removeContact,
            onQuietHours = viewModel::setQuietHours,
        ),
    )
}

@Composable
fun RulesScreen(
    state: RulesUiState,
    contactsPermission: Boolean,
    actions: RulesActions = RulesActions(),
) {
    ScreenScaffold(stringResource(R.string.title_rules)) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(stringResource(R.string.rules_apps)) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = actions.onQuery,
                    label = { Text(stringResource(R.string.journal_search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.apps.isEmpty()) {
                    Text(stringResource(R.string.rules_apps_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    stringResource(R.string.rules_never_removed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("never_removed_note"),
                )
                state.apps.forEach { app -> AppModeRow(app, actions.onMode) }
            }
            SectionCard(stringResource(R.string.rules_keywords)) {
                Text(stringResource(R.string.rules_green), style = MaterialTheme.typography.labelLarge)
                Chips(state.settings.greenKeywords) { actions.onRemoveKeyword(KeywordGroup.GREEN, it) }
                AddField(stringResource(R.string.rules_add_keyword)) { actions.onAddKeyword(KeywordGroup.GREEN, it) }
                Text(stringResource(R.string.rules_red), style = MaterialTheme.typography.labelLarge)
                Chips(state.settings.redKeywords) { actions.onRemoveKeyword(KeywordGroup.RED, it) }
                AddField(stringResource(R.string.rules_add_keyword)) { actions.onAddKeyword(KeywordGroup.RED, it) }
                TextButton(onClick = actions.onResetKeywords) { Text(stringResource(R.string.rules_reset_keywords)) }
            }
            SectionCard(stringResource(R.string.rules_contacts)) {
                if (!contactsPermission) {
                    Text(stringResource(R.string.rules_contacts_permission), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (state.settings.importantContacts.isEmpty()) {
                    Text(stringResource(R.string.rules_contacts_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Chips(state.settings.importantContacts.sorted(), actions.onRemoveContact)
                AddField(stringResource(R.string.rules_add_contact), actions.onAddContact)
            }
            SectionCard(stringResource(R.string.rules_quiet)) {
                QuietHoursEditor(state.settings.quietHours, actions.onQuietHours)
            }
        }
    }
}

@Composable
private fun QuietHoursEditor(quiet: QuietHours, onChange: (QuietHours) -> Unit) {
    val context = LocalContext.current
    fun pick(minute: Int, apply: (Int) -> QuietHours) {
        TimePickerDialog(context, { _, h, m -> onChange(apply(h * 60 + m)) }, minute / 60, minute % 60, true).show()
    }
    SwitchRow(stringResource(R.string.rules_quiet), checked = quiet.enabled, onCheckedChange = { onChange(quiet.copy(enabled = it)) })
    Text(
        stringResource(R.string.rules_quiet_range, formatMinute(quiet.startMinute), formatMinute(quiet.endMinute)),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { pick(quiet.startMinute) { quiet.copy(startMinute = it) } }) {
            Text(stringResource(R.string.rules_quiet_start))
        }
        OutlinedButton(onClick = { pick(quiet.endMinute) { quiet.copy(endMinute = it) } }) {
            Text(stringResource(R.string.rules_quiet_end))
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
        if (app.mode == AppMode.REMOVE && isNeverRemoved(app.packageName)) {
            Text(
                stringResource(R.string.rules_protected_app),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("protected_hint_${app.packageName}"),
            )
        }
    }
}

@Composable
private fun AddField(label: String, onAdd: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(label) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = {
                onAdd(text)
                text = ""
            },
            enabled = text.isNotBlank(),
        ) { Text(stringResource(R.string.rules_add)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(words: List<String>, onRemove: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        words.forEach { word ->
            InputChip(
                selected = false,
                onClick = { onRemove(word) },
                label = { Text(word) },
                trailingIcon = { Icon(Icons.Filled.Close, contentDescription = null) },
            )
        }
    }
}
