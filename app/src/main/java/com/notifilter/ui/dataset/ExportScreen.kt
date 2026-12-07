package com.notifilter.ui.dataset

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.notifilter.R
import com.notifilter.dataset.DatasetExporter
import com.notifilter.dataset.DatasetRow
import com.notifilter.dataset.ExportOptions
import com.notifilter.ui.common.ScreenScaffold
import com.notifilter.ui.common.SectionCard
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class ExportUiState(
    val options: ExportOptions = ExportOptions(),
    val count: Int = 0,
    val preview: List<DatasetRow> = emptyList(),
    /** Name offered to the system file picker. */
    val fileName: String = "",
    /** Rows written by the last save, or -1 after a failure. */
    val lastResult: Int? = null,
)

@HiltViewModel
class ExportViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val exporter: DatasetExporter,
) : ViewModel() {
    private val _state = MutableStateFlow(ExportUiState(fileName = exporter.fileName()))
    val state: StateFlow<ExportUiState> = _state.asStateFlow()

    init {
        refresh(ExportOptions())
    }

    fun setOptions(options: ExportOptions) = refresh(options)

    private fun refresh(options: ExportOptions) {
        viewModelScope.launch {
            _state.value = _state.value.copy(
                options = options,
                count = exporter.count(options),
                preview = exporter.preview(options),
                fileName = exporter.fileName(),
                lastResult = null,
            )
        }
    }

    /** Writes into the document the user picked in the system file dialog. */
    fun saveTo(uri: android.net.Uri) {
        viewModelScope.launch {
            val written = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "w")?.use { exporter.write(it, _state.value.options) }
                        ?: error("no stream")
                }
            }.getOrDefault(-1)
            _state.value = _state.value.copy(lastResult = written)
        }
    }

    /** Writes a cache file and returns its shareable content Uri, or null on failure. */
    suspend fun prepareShare(): android.net.Uri? = runCatching {
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            val file = File(dir, _state.value.fileName)
            file.outputStream().use { exporter.write(it, _state.value.options) }
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }
    }.getOrNull()

    fun shareFailed() {
        _state.value = _state.value.copy(lastResult = -1)
    }
}

@Composable
fun ExportRoute(onBack: () -> Unit, viewModel: ExportViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-ndjson")) { uri ->
        if (uri != null) viewModel.saveTo(uri)
    }
    ExportScreen(
        state = state,
        onBack = onBack,
        onOptions = viewModel::setOptions,
        onSave = { picker.launch(state.fileName) },
        onShare = {
            scope.launch {
                val uri = viewModel.prepareShare()
                if (uri == null) {
                    viewModel.shareFailed()
                } else {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "application/x-ndjson"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(send, null))
                }
            }
        },
    )
}

@Composable
fun ExportScreen(
    state: ExportUiState,
    onBack: () -> Unit,
    onOptions: (ExportOptions) -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    val o = state.options
    ScreenScaffold(stringResource(R.string.title_export), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(stringResource(R.string.dataset_export)) {
                OptionRow(stringResource(R.string.export_manual_only), o.manualOnly, "opt_manual") { onOptions(o.copy(manualOnly = it)) }
                OptionRow(stringResource(R.string.export_include_sensitive), o.includeSensitive, "opt_sensitive") { onOptions(o.copy(includeSensitive = it)) }
                if (o.includeSensitive) Warning(stringResource(R.string.export_warn_sensitive), "warn_sensitive")
                OptionRow(stringResource(R.string.export_include_unsafe), o.includeUnsafe, "opt_unsafe") { onOptions(o.copy(includeUnsafe = it)) }
                if (o.includeUnsafe) Warning(stringResource(R.string.export_warn_unsafe), "warn_unsafe")
                Text(stringResource(R.string.export_count, state.count), Modifier.testTag("export_count"))
            }

            SectionCard(stringResource(R.string.export_preview_title), Modifier.testTag("export_preview")) {
                if (state.preview.isEmpty()) {
                    Text(stringResource(R.string.export_preview_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                state.preview.forEach { row ->
                    val label = stringResource(if (row.label == 1) R.string.export_label_important else R.string.export_label_noise)
                    Text(
                        stringResource(R.string.export_preview_row, row.appLabel, label, listOf(row.title, row.text).filter { it.isNotBlank() }.joinToString(" — ")),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            Text(state.fileName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onSave, Modifier.fillMaxWidth().testTag("btn_save"), enabled = state.count > 0) {
                Text(stringResource(R.string.export_save))
            }
            OutlinedButton(onClick = onShare, Modifier.fillMaxWidth().testTag("btn_share"), enabled = state.count > 0) {
                Text(stringResource(R.string.export_share))
            }
            state.lastResult?.let {
                Text(
                    if (it >= 0) stringResource(R.string.export_saved, it) else stringResource(R.string.export_failed),
                    color = if (it >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun OptionRow(title: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
        Text(title, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Warning(text: String, tag: String) {
    Text(text, Modifier.testTag(tag), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}
