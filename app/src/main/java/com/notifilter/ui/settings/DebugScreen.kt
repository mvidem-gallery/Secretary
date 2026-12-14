package com.notifilter.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.notifilter.R
import com.notifilter.data.remote.ServerSettingsSource
import com.notifilter.dataset.debug.CounterResult
import com.notifilter.dataset.debug.CounterStatus
import com.notifilter.dataset.debug.DebugTools
import com.notifilter.ui.common.SHOW_SERVER_UI
import com.notifilter.ui.common.ScreenScaffold
import com.notifilter.ui.common.SectionCard
import com.notifilter.ui.common.SwitchRow
import com.notifilter.ui.state.DATASET_TARGET
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The last result shown under the buttons. */
sealed interface DebugMessage {
    data class Posted(val shown: Int) : DebugMessage
    data class Counter(val result: CounterResult) : DebugMessage
    data class Removed(val count: Int) : DebugMessage
}

@HiltViewModel
class DebugViewModel @Inject constructor(
    private val tools: DebugTools,
    private val server: ServerSettingsSource,
) : ViewModel() {
    private val message = MutableStateFlow<DebugMessage?>(null)
    val last: StateFlow<DebugMessage?> = message

    val useFakeModel: StateFlow<Boolean> = server.observe().map { it.useFakeModel }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun postTest() {
        viewModelScope.launch { message.value = DebugMessage.Posted(tools.postTestNotifications()) }
    }

    fun setCounter() {
        viewModelScope.launch { message.value = DebugMessage.Counter(tools.setCounterBelowTarget()) }
    }

    fun removeSynthetic() {
        viewModelScope.launch { message.value = DebugMessage.Removed(tools.removeSyntheticRows()) }
    }

    fun setUseFakeModel(value: Boolean) {
        viewModelScope.launch { server.setUseFakeModel(value) }
    }
}

@Composable
fun DebugRoute(onBack: () -> Unit, viewModel: DebugViewModel = hiltViewModel()) {
    val last by viewModel.last.collectAsStateWithLifecycle()
    val fake by viewModel.useFakeModel.collectAsStateWithLifecycle()
    // Asks for the notification permission first on Android 13+; a refusal shows up as "0 shown".
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.postTest()
    }
    DebugScreen(
        last = last,
        useFakeModel = fake,
        onBack = onBack,
        onPost = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                viewModel.postTest()
            }
        },
        onCounter = viewModel::setCounter,
        onRemove = viewModel::removeSynthetic,
        onFakeModel = viewModel::setUseFakeModel,
    )
}

@Composable
fun DebugScreen(
    last: DebugMessage?,
    useFakeModel: Boolean,
    onBack: () -> Unit = {},
    onPost: () -> Unit = {},
    onCounter: () -> Unit = {},
    onRemove: () -> Unit = {},
    onFakeModel: (Boolean) -> Unit = {},
    target: Int = DATASET_TARGET,
) {
    ScreenScaffold(stringResource(R.string.title_debug), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(stringResource(R.string.debug_post)) {
                Text(stringResource(R.string.debug_post_desc), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onPost, modifier = Modifier.testTag("debug_post")) {
                    Text(stringResource(R.string.debug_post))
                }
            }
            SectionCard(stringResource(R.string.debug_counter, target - 1)) {
                Text(stringResource(R.string.debug_counter_desc, target), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onCounter, modifier = Modifier.testTag("debug_counter")) {
                    Text(stringResource(R.string.debug_counter, target - 1))
                }
                OutlinedButton(onClick = onRemove, modifier = Modifier.testTag("debug_remove")) {
                    Text(stringResource(R.string.debug_remove))
                }
            }
            if (last != null) {
                Text(messageText(last), Modifier.testTag("debug_message"), color = MaterialTheme.colorScheme.primary)
            }
            // The fake model stands in for the server, which decides nothing while the model runs on the phone.
            if (SHOW_SERVER_UI) {
                SectionCard(stringResource(R.string.set_debug_fake)) {
                    SwitchRow(
                        title = stringResource(R.string.set_debug_fake),
                        checked = useFakeModel,
                        onCheckedChange = onFakeModel,
                        description = stringResource(R.string.set_debug_fake_desc),
                        modifier = Modifier.testTag("server_debug_row"),
                        switchModifier = Modifier.testTag("server_debug_fake"),
                    )
                }
            }
        }
    }
}

@Composable
private fun messageText(message: DebugMessage): String = when (message) {
    is DebugMessage.Posted ->
        if (message.shown == 0) stringResource(R.string.debug_post_denied) else stringResource(R.string.debug_posted, message.shown)
    is DebugMessage.Counter -> when (message.result.status) {
        CounterStatus.DONE -> stringResource(R.string.debug_counter_done, message.result.total, message.result.added)
        CounterStatus.TOO_MANY_REAL_ROWS -> stringResource(R.string.debug_counter_too_many, message.result.realRows)
        CounterStatus.UNAVAILABLE -> stringResource(R.string.debug_counter_unavailable)
    }
    is DebugMessage.Removed -> stringResource(R.string.debug_removed, message.count)
}
