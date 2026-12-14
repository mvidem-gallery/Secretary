package com.notifilter.ui.dataset

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.notifilter.R
import com.notifilter.data.DatasetRecord
import com.notifilter.data.remote.ServerSettings
import com.notifilter.data.remote.ServerSettingsSource
import com.notifilter.dataset.DatasetProgressTracker
import com.notifilter.dataset.LabelResolver
import kotlinx.coroutines.flow.combine
import com.notifilter.ui.common.LabeledValue
import com.notifilter.ui.common.SHOW_SERVER_UI
import com.notifilter.ui.common.ScreenScaffold
import com.notifilter.ui.common.SectionCard
import com.notifilter.ui.state.DatasetBrowseSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Spec 8.5 statistics. [collected] counts repeats too; [unique] does not. */
data class DatasetStats(
    val collected: Int = 0,
    val unique: Int = 0,
    val manual: Int = 0,
    val important: Int = 0,
    val noise: Int = 0,
    val sensitive: Int = 0,
    val unsafe: Int = 0,
) {
    companion object {
        fun of(records: List<DatasetRecord>) = DatasetStats(
            collected = records.sumOf { it.duplicates.coerceAtLeast(1) },
            unique = records.size,
            manual = records.count { it.manualLabel != null },
            important = records.count { it.manualLabel == 1 },
            noise = records.count { it.manualLabel == 0 },
            sensitive = records.count { it.sensitive },
            unsafe = records.count { it.unsafe },
        )
    }
}

/** Real state of the "Синхронізація з сервером" block: [pending] labeled rows still to send, [synced] already sent. */
data class DatasetSync(
    val connected: Boolean = false,
    val sendLabels: Boolean = false,
    val synced: Int = 0,
    val pending: Int = 0,
) {
    companion object {
        fun of(records: List<DatasetRecord>, server: ServerSettings): DatasetSync {
            // Same rule as the upload: only labeled rows that are neither sensitive nor unsafe are ever sent.
            val sendable = records.filter { !it.sensitive && !it.unsafe && LabelResolver.resolve(it) != null }
            return DatasetSync(
                connected = server.serverEnabled,
                sendLabels = server.sendLabels,
                synced = sendable.count { it.synced },
                pending = sendable.count { !it.synced },
            )
        }
    }
}

data class DatasetUiState(
    val stats: DatasetStats = DatasetStats(),
    val records: List<DatasetRecord> = emptyList(),
    val canDelete: Boolean = false,
    val sync: DatasetSync = DatasetSync(),
)

/** Shared by the dataset screen and the record list: both reload when the dataset or the labels change. */
@HiltViewModel
class DatasetViewModel @Inject constructor(
    tracker: DatasetProgressTracker,
    private val source: DatasetBrowseSource,
    private val server: ServerSettingsSource,
) : ViewModel() {
    private val _state = MutableStateFlow(DatasetUiState(canDelete = source.canDelete))
    val state: StateFlow<DatasetUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { combine(tracker.observe(), server.observe()) { _, s -> s }.collect { reload(it) } }
    }

    private suspend fun reload(settings: ServerSettings? = null) {
        val records = source.records()
        val s = settings ?: server.current()
        _state.value = DatasetUiState(DatasetStats.of(records), records, source.canDelete, DatasetSync.of(records, s))
    }

    fun setLabel(id: String, important: Boolean) {
        viewModelScope.launch { source.setLabel(id, important); reload() }
    }

    fun delete(id: String) {
        viewModelScope.launch { source.delete(id); reload() }
    }

    fun clear() {
        viewModelScope.launch { source.clear(); reload() }
    }
}

@Composable
fun DatasetRoute(
    onBack: () -> Unit,
    onLabel: () -> Unit,
    onBrowse: () -> Unit,
    onExport: () -> Unit,
    onServerSettings: () -> Unit,
    viewModel: DatasetViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    DatasetScreen(state, onBack, onLabel, onBrowse, onExport, onServerSettings, onClear = viewModel::clear)
}

@Composable
fun DatasetScreen(
    state: DatasetUiState,
    onBack: () -> Unit,
    onLabel: () -> Unit,
    onBrowse: () -> Unit,
    onExport: () -> Unit,
    onServerSettings: () -> Unit,
    onClear: () -> Unit,
) {
    var confirmClear by remember { mutableStateOf(false) }
    ScreenScaffold(stringResource(R.string.title_dataset), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val s = state.stats
            SectionCard(stringResource(R.string.dataset_stats_title), Modifier.testTag("dataset_stats")) {
                LabeledValue(stringResource(R.string.dataset_stat_collected), s.collected.toString())
                LabeledValue(stringResource(R.string.dataset_stat_unique), s.unique.toString())
                LabeledValue(stringResource(R.string.dataset_stat_manual), s.manual.toString())
                LabeledValue(stringResource(R.string.dataset_stat_important_noise), "${s.important} / ${s.noise}")
                LabeledValue(stringResource(R.string.dataset_stat_sensitive), s.sensitive.toString())
                LabeledValue(stringResource(R.string.dataset_stat_unsafe), s.unsafe.toString())
            }

            Button(onClick = onLabel, Modifier.fillMaxWidth()) { Text(stringResource(R.string.dataset_label_action)) }
            OutlinedButton(onClick = onBrowse, Modifier.fillMaxWidth()) { Text(stringResource(R.string.dataset_browse)) }
            OutlinedButton(onClick = onExport, Modifier.fillMaxWidth()) { Text(stringResource(R.string.dataset_export)) }
            OutlinedButton(
                onClick = { confirmClear = true },
                Modifier.fillMaxWidth().testTag("btn_clear"),
                enabled = state.canDelete,
            ) { Text(stringResource(R.string.dataset_clear)) }

            if (SHOW_SERVER_UI) {
                SectionCard(stringResource(R.string.dataset_sync_title), Modifier.testTag("dataset_sync")) {
                    val sync = state.sync
                    val status = when {
                        !sync.connected -> stringResource(R.string.dataset_sync_off)
                        !sync.sendLabels -> stringResource(R.string.dataset_sync_labels_off)
                        else -> stringResource(R.string.dataset_sync_progress, sync.synced, sync.synced + sync.pending)
                    }
                    Text(status, Modifier.testTag("dataset_sync_status"), style = MaterialTheme.typography.bodyLarge)
                    OutlinedButton(onClick = onServerSettings) { Text(stringResource(R.string.dataset_sync_settings)) }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.dataset_clear_title)) },
            text = { Text(stringResource(R.string.dataset_clear_body)) },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; onClear() }) { Text(stringResource(R.string.dataset_clear_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.dataset_cancel)) }
            },
        )
    }
}
