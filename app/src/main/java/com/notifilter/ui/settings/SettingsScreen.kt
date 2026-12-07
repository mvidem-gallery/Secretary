package com.notifilter.ui.settings

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.notifilter.BuildConfig
import com.notifilter.R
import com.notifilter.data.repo.RulesSource
import com.notifilter.data.repo.SettingsSource
import com.notifilter.ui.common.LabeledValue
import com.notifilter.ui.common.ScreenScaffold
import com.notifilter.ui.common.SectionCard
import com.notifilter.ui.common.SwitchRow
import com.notifilter.ui.common.batteryExemptionIntent
import com.notifilter.ui.common.formatMinute
import com.notifilter.ui.common.listenerSettingsIntent
import com.notifilter.ui.common.rememberSystemAccess
import com.notifilter.ui.common.startSafely
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Values shown in the filtering section: the rule settings the pipeline reads plus the app settings. */
data class SettingsUiState(
    /** null = the remove action cancels the notification. */
    val removeSnoozeMinutes: Int? = null,
    val removeSilently: Boolean = false,
    val summaryEnabled: Boolean = false,
    val summaryTimeMinute: Int = 21 * 60,
    val retentionDays: Int = DEFAULT_RETENTION_DAYS,
) {
    companion object {
        const val DEFAULT_RETENTION_DAYS = 7
        val RETENTION_OPTIONS = listOf(1, 7, 30)
        val SNOOZE_OPTIONS = listOf(15, 30, 60, 120)
        const val DEFAULT_SNOOZE = 30
        const val DEFAULT_THRESHOLD = 0.85f
    }
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val rules: RulesSource,
    private val settings: SettingsSource,
) : ViewModel() {
    val state: StateFlow<SettingsUiState> = combine(rules.observeSettings(), settings.observe()) { r, s ->
        SettingsUiState(
            removeSnoozeMinutes = r.removeSnoozeMinutes,
            removeSilently = s.removeSilently,
            summaryEnabled = s.dailySummaryEnabled,
            summaryTimeMinute = s.dailySummaryMinute,
            retentionDays = s.journalRetentionDays,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun removeAction(silently: Boolean) {
        viewModelScope.launch {
            rules.setRemoveSnoozeMinutes(null)
            settings.setRemoveSilently(silently)
        }
    }

    fun snooze(minutes: Int) {
        viewModelScope.launch { rules.setRemoveSnoozeMinutes(minutes) }
    }

    fun setSummary(enabled: Boolean, minute: Int) {
        viewModelScope.launch { settings.setDailySummary(enabled, minute) }
    }

    fun setRetention(days: Int) {
        viewModelScope.launch { settings.setJournalRetentionDays(days) }
    }
}

@Composable
fun SettingsRoute(onOpenDataset: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val access by rememberSystemAccess()
    val context = LocalContext.current
    SettingsScreen(
        state = state,
        listenerAccess = access.listenerAccess,
        batteryUnrestricted = access.batteryUnrestricted,
        manufacturer = Build.MANUFACTURER.orEmpty(),
        onOpenListener = { context.startSafely(listenerSettingsIntent()) },
        onOpenBattery = { context.startSafely(batteryExemptionIntent(context)) },
        onOpenDataset = onOpenDataset,
        onRemoveAction = viewModel::removeAction,
        onSnooze = viewModel::snooze,
        onSummary = viewModel::setSummary,
        onRetention = viewModel::setRetention,
    )
}

private val OEM_WITH_HINTS = setOf("xiaomi", "samsung", "huawei")

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    listenerAccess: Boolean,
    batteryUnrestricted: Boolean,
    manufacturer: String,
    onOpenListener: () -> Unit,
    onOpenBattery: () -> Unit,
    onOpenDataset: () -> Unit,
    onRemoveAction: (silently: Boolean) -> Unit = {},
    onSnooze: (minutes: Int) -> Unit = {},
    onSummary: (enabled: Boolean, minute: Int) -> Unit = { _, _ -> },
    onRetention: (days: Int) -> Unit = {},
) {
    var pickTime by remember { mutableStateOf(false) }
    ScreenScaffold(stringResource(R.string.title_settings)) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(stringResource(R.string.set_filtering)) {
                Text(stringResource(R.string.set_unimportant_action), style = MaterialTheme.typography.bodyLarge)
                val snoozing = state.removeSnoozeMinutes != null
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !snoozing && !state.removeSilently,
                        onClick = { onRemoveAction(false) },
                        label = { Text(stringResource(R.string.set_action_remove)) },
                        modifier = Modifier.testTag("action_remove"),
                    )
                    FilterChip(
                        selected = !snoozing && state.removeSilently,
                        onClick = { onRemoveAction(true) },
                        label = { Text(stringResource(R.string.set_action_remove_silent)) },
                        modifier = Modifier.testTag("action_remove_silent"),
                    )
                }
                FilterChip(
                    selected = snoozing,
                    onClick = { onSnooze(state.removeSnoozeMinutes ?: SettingsUiState.DEFAULT_SNOOZE) },
                    label = { Text(stringResource(R.string.set_action_snooze, state.removeSnoozeMinutes ?: SettingsUiState.DEFAULT_SNOOZE)) },
                    modifier = Modifier.testTag("action_snooze"),
                )
                if (snoozing) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SettingsUiState.SNOOZE_OPTIONS.forEach { m ->
                            FilterChip(
                                selected = m == state.removeSnoozeMinutes,
                                onClick = { onSnooze(m) },
                                label = { Text(stringResource(R.string.set_snooze_minutes, m)) },
                            )
                        }
                    }
                } else if (state.removeSilently) {
                    Text(
                        stringResource(R.string.set_action_remove_silently_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LabeledValue(stringResource(R.string.set_doubtful), stringResource(R.string.set_doubtful_value))
                SwitchRow(
                    stringResource(R.string.set_summary),
                    checked = state.summaryEnabled,
                    onCheckedChange = { onSummary(it, state.summaryTimeMinute) },
                    modifier = Modifier.testTag("summary_switch"),
                )
                if (state.summaryEnabled) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(stringResource(R.string.set_summary_time), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        TextButton(onClick = { pickTime = true }, modifier = Modifier.testTag("summary_time")) {
                            Text(formatMinute(state.summaryTimeMinute))
                        }
                    }
                }
                Text(stringResource(R.string.set_retention), style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsUiState.RETENTION_OPTIONS.forEach { days ->
                        FilterChip(
                            selected = days == state.retentionDays,
                            onClick = { onRetention(days) },
                            label = { Text(stringResource(R.string.set_retention_days, days)) },
                            modifier = Modifier.testTag("retention_$days"),
                        )
                    }
                }
                Text(stringResource(R.string.set_sensitive), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.set_sensitive_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            ServerBlock()

            SectionCard(stringResource(R.string.set_dataset)) {
                OutlinedButton(onClick = onOpenDataset) { Text(stringResource(R.string.title_dataset)) }
            }

            SectionCard(stringResource(R.string.set_system)) {
                StatusRow(stringResource(R.string.set_listener), listenerAccess, onOpenListener)
                StatusRow(stringResource(R.string.set_battery), batteryUnrestricted, onOpenBattery)
                LabeledValue(stringResource(R.string.set_version), BuildConfig.VERSION_NAME)
                if (manufacturer.lowercase() in OEM_WITH_HINTS) {
                    Text(
                        stringResource(R.string.set_oem_hint, manufacturer),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    if (pickTime) {
        SummaryTimeDialog(
            initialMinute = state.summaryTimeMinute,
            onDismiss = { pickTime = false },
            onConfirm = { pickTime = false; onSummary(state.summaryEnabled, it) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SummaryTimeDialog(initialMinute: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    val picker = rememberTimePickerState(initialHour = initialMinute / 60, initialMinute = initialMinute % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.set_summary_time)) },
        text = { TimePicker(state = picker) },
        confirmButton = { TextButton(onClick = { onConfirm(picker.hour * 60 + picker.minute) }) { Text(stringResource(R.string.set_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dataset_cancel)) } },
    )
}

/** Spec 8.6 "Сервер (ШІ)": every control is present and disabled until the server layer is connected (plan step 7). */
@Composable
private fun ServerBlock() {
    SectionCard(stringResource(R.string.set_server)) {
        Text(
            stringResource(R.string.server_not_connected) + " · " + stringResource(R.string.model_not_trained),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = "", onValueChange = {}, enabled = false, singleLine = true,
            label = { Text(stringResource(R.string.set_server_url)) },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = "", onValueChange = {}, enabled = false, singleLine = true,
            label = { Text(stringResource(R.string.set_server_token)) },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(onClick = {}, enabled = false) { Text(stringResource(R.string.set_server_test)) }
        SwitchRow(
            title = stringResource(R.string.set_server_use_model),
            checked = false,
            onCheckedChange = null,
            description = stringResource(R.string.set_server_use_model_desc),
        )
        Text(stringResource(R.string.set_server_threshold, "%.2f".format(SettingsUiState.DEFAULT_THRESHOLD)))
        Slider(value = SettingsUiState.DEFAULT_THRESHOLD, onValueChange = {}, valueRange = 0.70f..0.95f, enabled = false)
        SwitchRow(stringResource(R.string.set_server_send_labels), checked = false, onCheckedChange = null)
    }
}

@Composable
private fun StatusRow(label: String, ok: Boolean, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(if (ok) R.string.status_granted else R.string.status_not_granted),
                style = MaterialTheme.typography.bodySmall,
                color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }
        if (!ok) TextButton(onClick = onOpen) { Text(stringResource(R.string.set_open_settings)) }
    }
}
