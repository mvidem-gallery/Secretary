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
import androidx.compose.material3.FilterChip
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
import com.notifilter.classify.RuleSettingsSource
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Values shown in the filtering section: read from the rule settings the pipeline really uses. */
data class SettingsUiState(
    val removeSnoozeMinutes: Int? = null,
    val summaryTimeMinute: Int = 21 * 60,
    val retentionDays: Int = DEFAULT_RETENTION_DAYS,
) {
    companion object {
        const val DEFAULT_RETENTION_DAYS = 7
        val RETENTION_OPTIONS = listOf(1, 7, 30)
        const val DEFAULT_THRESHOLD = 0.85f
    }
}

@HiltViewModel
class SettingsViewModel @Inject constructor(private val source: RuleSettingsSource) : ViewModel() {
    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            _state.value = _state.value.copy(removeSnoozeMinutes = source.load().removeSnoozeMinutes)
        }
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
) {
    ScreenScaffold(stringResource(R.string.title_settings)) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(stringResource(R.string.set_filtering)) {
                val action = state.removeSnoozeMinutes?.let { stringResource(R.string.set_action_snooze, it) }
                    ?: stringResource(R.string.set_action_remove)
                LabeledValue(stringResource(R.string.set_unimportant_action), action)
                LabeledValue(stringResource(R.string.set_doubtful), stringResource(R.string.set_doubtful_value))
                SwitchRow(stringResource(R.string.set_summary), checked = false, onCheckedChange = null)
                LabeledValue(stringResource(R.string.set_summary), formatMinute(state.summaryTimeMinute))
                Text(stringResource(R.string.set_retention), style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsUiState.RETENTION_OPTIONS.forEach { days ->
                        FilterChip(
                            selected = days == state.retentionDays,
                            onClick = {},
                            enabled = false,
                            label = { Text(stringResource(R.string.set_retention_days, days)) },
                        )
                    }
                }
                Text(stringResource(R.string.unavailable_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
