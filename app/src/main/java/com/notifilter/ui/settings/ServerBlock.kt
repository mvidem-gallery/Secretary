package com.notifilter.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.notifilter.R
import com.notifilter.data.remote.ConnectionResult
import com.notifilter.data.remote.ServerRepository
import com.notifilter.data.remote.ServerSettings
import com.notifilter.data.remote.ServerSettingsRepository
import com.notifilter.data.remote.ServerSettingsSource
import com.notifilter.ui.common.SectionCard
import com.notifilter.ui.common.SwitchRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the last press of "Перевірити з'єднання" ended with; cleared when the URL or the token changes. */
enum class CheckOutcome { OK, NOT_CONFIGURED, UNAUTHORIZED, FAILED }

data class ServerUiState(
    val settings: ServerSettings = ServerSettings(),
    val checking: Boolean = false,
    val outcome: CheckOutcome? = null,
)

@HiltViewModel
class ServerViewModel @Inject constructor(
    private val settings: ServerSettingsSource,
    private val repository: ServerRepository,
) : ViewModel() {
    private val checking = MutableStateFlow(false)
    private val outcome = MutableStateFlow<CheckOutcome?>(null)

    val state: StateFlow<ServerUiState> = combine(settings.observe(), checking, outcome) { s, c, o ->
        ServerUiState(s, c, o)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ServerUiState())

    fun setUrl(url: String) {
        outcome.value = null
        viewModelScope.launch { settings.setServerUrl(url) }
    }

    fun setToken(token: String) {
        outcome.value = null
        viewModelScope.launch { settings.setToken(token) }
    }

    fun check() {
        if (checking.value) return
        checking.value = true
        viewModelScope.launch {
            try {
                outcome.value = when (repository.checkConnection()) {
                    is ConnectionResult.Ok -> CheckOutcome.OK
                    ConnectionResult.NotConfigured -> CheckOutcome.NOT_CONFIGURED
                    ConnectionResult.Unauthorized -> CheckOutcome.UNAUTHORIZED
                    ConnectionResult.Failed -> CheckOutcome.FAILED
                }
            } finally {
                checking.value = false
            }
        }
    }

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setServerEnabled(enabled) }
    }

    fun setThreshold(value: Float) {
        viewModelScope.launch { settings.setRemoveThreshold(value.toDouble()) }
    }

    fun setSendLabels(value: Boolean) {
        viewModelScope.launch { settings.setSendLabels(value) }
    }

    fun setUseFakeModel(value: Boolean) {
        viewModelScope.launch { settings.setUseFakeModel(value) }
    }
}

@Composable
private fun statusLine(state: ServerUiState): String {
    val s = state.settings
    if (state.checking) return stringResource(R.string.server_checking)
    when (state.outcome) {
        CheckOutcome.UNAUTHORIZED -> return stringResource(R.string.server_err_unauthorized)
        CheckOutcome.FAILED -> return stringResource(R.string.server_err_failed)
        CheckOutcome.NOT_CONFIGURED -> return stringResource(R.string.server_err_not_configured)
        else -> Unit
    }
    val st = s.status
    if (!st.connectionVerified) return stringResource(R.string.server_not_connected)
    val version = st.serverVersion.orEmpty()
    return if (st.modelTrained == true) {
        val metrics = if (st.recallImportant != null && st.precisionNoise != null) {
            " · recall %.2f · precision %.2f".format(st.recallImportant, st.precisionNoise)
        } else {
            ""
        }
        stringResource(R.string.server_model_line, st.modelVersion ?: version) + metrics
    } else {
        stringResource(R.string.server_untrained_line, version)
    }
}

/**
 * Spec 8.6 "Сервер (ШІ)". Stateless apart from the text drafts: the URL is saved on every change (which also resets the
 * verified status in the settings layer), and the token is saved once (button or focus loss), only ever written, never read back.
 */
@Composable
fun ServerBlock(
    state: ServerUiState,
    onUrl: (String) -> Unit = {},
    onToken: (String) -> Unit = {},
    onCheck: () -> Unit = {},
    onEnabled: (Boolean) -> Unit = {},
    onThreshold: (Float) -> Unit = {},
    onSendLabels: (Boolean) -> Unit = {},
    onOpenAiSees: () -> Unit = {},
) {
    val s = state.settings
    var url by remember { mutableStateOf(s.serverUrl) }
    LaunchedEffect(s.serverUrl) { if (url.trim() != s.serverUrl) url = s.serverUrl }
    var token by remember { mutableStateOf("") }
    var warned by rememberSaveable { mutableStateOf(false) }
    var showWarning by remember { mutableStateOf(false) }
    var drag by remember(s.removeThreshold) { mutableFloatStateOf(s.removeThreshold.toFloat()) }

    SectionCard(stringResource(R.string.set_server), Modifier.testTag("server_block")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.checking) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
                statusLine(state),
                Modifier.testTag("server_status"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val cleartextHint = needsCleartextHint(url)
        OutlinedTextField(
            value = url,
            onValueChange = { url = it; onUrl(it) },
            singleLine = true,
            isError = cleartextHint,
            supportingText = if (cleartextHint) {
                { Text(stringResource(R.string.server_url_cleartext_hint), Modifier.testTag("server_url_hint")) }
            } else {
                null
            },
            label = { Text(stringResource(R.string.set_server_url)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth().testTag("server_url"),
        )
        // The token is saved once: on "Зберегти" or when the field loses focus, never per keystroke.
        val saveToken = {
            if (token.isNotEmpty()) {
                onToken(token)
                token = ""
            }
        }
        var tokenFocused by remember { mutableStateOf(false) }
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            singleLine = true,
            label = { Text(stringResource(R.string.set_server_token)) },
            placeholder = { if (s.hasToken) Text("••••••••") },
            supportingText = { if (s.hasToken) Text(stringResource(R.string.server_token_saved)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { saveToken() }),
            modifier = Modifier.fillMaxWidth().testTag("server_token").onFocusChanged {
                if (tokenFocused && !it.isFocused) saveToken()
                tokenFocused = it.isFocused
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = saveToken, enabled = token.isNotEmpty(), modifier = Modifier.testTag("server_token_save")) {
                Text(stringResource(R.string.server_token_save))
            }
            if (s.hasToken) {
                TextButton(onClick = { token = ""; onToken("") }, Modifier.testTag("server_token_clear")) {
                    Text(stringResource(R.string.server_token_clear))
                }
            }
        }
        OutlinedButton(
            onClick = { if (warned) onCheck() else showWarning = true },
            enabled = !state.checking,
            modifier = Modifier.testTag("server_check"),
        ) { Text(stringResource(R.string.set_server_test)) }
        Text(
            stringResource(R.string.server_check_warning),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SwitchRow(
            title = stringResource(R.string.set_server_use_model),
            checked = s.serverEnabled,
            onCheckedChange = onEnabled,
            enabled = s.canEnable,
            description = if (s.canEnable) null else stringResource(R.string.set_server_use_model_desc),
            switchModifier = Modifier.testTag("server_use_model"),
        )
        Text(stringResource(R.string.set_server_threshold, "%.2f".format(drag)))
        Slider(
            value = drag,
            onValueChange = { drag = it },
            onValueChangeFinished = { onThreshold(drag) },
            valueRange = ServerSettingsRepository.MIN_THRESHOLD.toFloat()..ServerSettingsRepository.MAX_THRESHOLD.toFloat(),
            steps = 4,
            modifier = Modifier.testTag("server_threshold"),
        )
        SwitchRow(
            stringResource(R.string.set_server_send_labels),
            checked = s.sendLabels,
            onCheckedChange = onSendLabels,
            switchModifier = Modifier.testTag("server_send_labels"),
        )
        OutlinedButton(onClick = onOpenAiSees, Modifier.testTag("server_ai_sees")) {
            Text(stringResource(R.string.set_ai_sees))
        }
    }

    if (showWarning) {
        AlertDialog(
            onDismissRequest = { showWarning = false },
            title = { Text(stringResource(R.string.set_server_test)) },
            text = { Text(stringResource(R.string.server_check_warning_dialog)) },
            confirmButton = {
                TextButton(onClick = { showWarning = false; warned = true; onCheck() }, Modifier.testTag("server_warning_ok")) {
                    Text(stringResource(R.string.server_check_go))
                }
            },
            dismissButton = { TextButton(onClick = { showWarning = false }) { Text(stringResource(R.string.dataset_cancel)) } },
        )
    }
}
