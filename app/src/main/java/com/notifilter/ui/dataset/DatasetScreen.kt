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
import com.notifilter.dataset.DatasetProgressTracker
import com.notifilter.ui.common.LabeledValue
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

data class DatasetUiState(
    val stats: DatasetStats = DatasetStats(),
    val records: List<DatasetRecord> = emptyList(),
    val canDelete: Boolean = false,
)

/** Shared by the dataset screen and the record list: both reload when the dataset or the labels change. */
@HiltViewModel
class DatasetViewModel @Inject constructor(
    tracker: DatasetProgressTracker,
    private val source: DatasetBrowseSource,
) : ViewModel() {
    private val _state = MutableStateFlow(DatasetUiState(canDelete = source.canDelete))
    val state: StateFlow<DatasetUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { tracker.observe().collect { reload() } }
    }

    private suspend fun reload() {
        val records = source.records()
        _state.value = DatasetUiState(DatasetStats.of(records), records, source.canDelete)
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
            if (!state.canDelete) {
                Text(
                    stringResource(R.string.dataset_delete_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard(stringResource(R.string.dataset_sync_title)) {
                LabeledValue(stringResource(R.string.dataset_sync_title), stringResource(R.string.dataset_sync_status))
                OutlinedButton(onClick = onServerSettings) { Text(stringResource(R.string.dataset_sync_settings)) }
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
