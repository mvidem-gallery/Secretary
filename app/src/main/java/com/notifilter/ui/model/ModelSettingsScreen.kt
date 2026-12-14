package com.notifilter.ui.model

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.notifilter.R
import com.notifilter.data.model.ModelRepository
import com.notifilter.ui.common.LabeledValue
import com.notifilter.ui.common.ScreenScaffold
import com.notifilter.ui.common.SectionCard
import com.notifilter.ui.common.SwitchRow
import com.notifilter.ui.theme.NotiFilterTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class ModelViewModel @Inject constructor(private val controller: ModelController) : ViewModel() {
    val state: StateFlow<ModelUiState> =
        controller.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ModelUiState.None)

    fun import(uri: Uri) {
        viewModelScope.launch { controller.import(uri) }
    }

    fun delete() {
        viewModelScope.launch { controller.delete() }
    }

    fun setUseModel(use: Boolean) {
        viewModelScope.launch { controller.setUseModel(use) }
    }

    fun setThreshold(threshold: Float) {
        viewModelScope.launch { controller.setThreshold(threshold) }
    }
}

/** Some file providers report a zip as a generic file, hence the wildcard; the importer validates the content. */
private val MODEL_MIME_TYPES = arrayOf("application/zip", "*/*")

@Composable
fun ModelSettingsRoute(onBack: () -> Unit, viewModel: ModelViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.import(uri)
    }
    ModelSettingsScreen(
        state = state,
        onImport = { picker.launch(MODEL_MIME_TYPES) },
        onDelete = viewModel::delete,
        onUseModelChange = viewModel::setUseModel,
        onThresholdChange = viewModel::setThreshold,
        onBack = onBack,
    )
}

@Composable
fun ModelSettingsScreen(
    state: ModelUiState,
    onImport: () -> Unit,
    onDelete: () -> Unit,
    onUseModelChange: (Boolean) -> Unit,
    onThresholdChange: (Float) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    ScreenScaffold(stringResource(R.string.title_model), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (state) {
                ModelUiState.None -> {
                    Text(stringResource(R.string.model_none), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.model_none_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ImportButton(R.string.model_import, onImport)
                }

                ModelUiState.Importing -> {
                    Text(stringResource(R.string.model_importing), style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }

                is ModelUiState.Active -> ActiveContent(state, onImport, onDelete, onUseModelChange, onThresholdChange)

                is ModelUiState.Error -> {
                    Text(stringResource(R.string.model_error_title), style = MaterialTheme.typography.titleMedium)
                    Text(state.message, color = MaterialTheme.colorScheme.error)
                    ImportButton(R.string.model_import, onImport)
                }
            }
        }
    }
}

@Composable
private fun ImportButton(label: Int, onImport: () -> Unit) {
    Button(onClick = onImport, Modifier.fillMaxWidth().testTag("model_import")) { Text(stringResource(label)) }
}

@Composable
private fun ActiveContent(
    model: ModelUiState.Active,
    onImport: () -> Unit,
    onDelete: () -> Unit,
    onUseModelChange: (Boolean) -> Unit,
    onThresholdChange: (Float) -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    if (model.error != null) {
        Text(model.error, color = MaterialTheme.colorScheme.error)
    }
    SectionCard(stringResource(R.string.model_info_title)) {
        LabeledValue(stringResource(R.string.model_version), model.version)
        LabeledValue(stringResource(R.string.model_trained_at), model.trainedAt)
        if (model.recall != null) {
            LabeledValue(
                stringResource(R.string.model_recall),
                "%.2f".format(model.recall),
                Modifier.testTag("model_recall"),
            )
        }
    }
    SectionCard(stringResource(R.string.model_use_title)) {
        SwitchRow(
            title = stringResource(R.string.model_use),
            checked = model.useModel,
            onCheckedChange = onUseModelChange,
            description = stringResource(R.string.model_use_desc),
            switchModifier = Modifier.testTag("model_use"),
        )
        var drag by remember(model.threshold) { mutableFloatStateOf(model.threshold) }
        Text(stringResource(R.string.model_threshold, "%.2f".format(drag)))
        Slider(
            value = drag,
            onValueChange = { drag = it },
            onValueChangeFinished = { onThresholdChange(drag) },
            valueRange = ModelRepository.MIN_THRESHOLD.toFloat()..ModelRepository.MAX_THRESHOLD.toFloat(),
            modifier = Modifier.testTag("model_threshold"),
        )
        Text(
            stringResource(R.string.model_threshold_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    ImportButton(R.string.model_import_other, onImport)
    OutlinedButton(onClick = { confirmDelete = true }, Modifier.fillMaxWidth().testTag("model_delete")) {
        Text(stringResource(R.string.model_delete))
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.model_delete_title)) },
            text = { Text(stringResource(R.string.model_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = { confirmDelete = false; onDelete() },
                    modifier = Modifier.testTag("model_delete_confirm"),
                ) { Text(stringResource(R.string.model_delete_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.dataset_cancel)) }
            },
        )
    }
}

@Composable
private fun ModelPreview(state: ModelUiState) {
    NotiFilterTheme { ModelSettingsScreen(state, {}, {}, {}, {}, onBack = {}) }
}

@Preview(name = "No model")
@Composable
private fun NoModelPreview() = ModelPreview(ModelUiState.None)

@Preview(name = "Importing")
@Composable
private fun ImportingPreview() = ModelPreview(ModelUiState.Importing)

@Preview(name = "Active")
@Composable
private fun ActivePreview() = ModelPreview(
    ModelUiState.Active("2026-12-10", "10.12.2026 18:40", recall = 0.98, threshold = 0.12f, useModel = true),
)

@Preview(name = "Error")
@Composable
private fun ErrorPreview() = ModelPreview(ModelUiState.Error("Файл пошкоджений або це не модель NotiFilter"))
