package com.notifilter.ui.dataset

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.notifilter.R
import com.notifilter.data.DatasetRecord
import com.notifilter.ui.common.ScreenScaffold
import com.notifilter.ui.common.formatDateTime

@Composable
fun RecordsRoute(onBack: () -> Unit, viewModel: DatasetViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    RecordsScreen(state, onBack, viewModel::setLabel, viewModel::delete)
}

@Composable
fun RecordsScreen(
    state: DatasetUiState,
    onBack: () -> Unit,
    onSetLabel: (id: String, important: Boolean) -> Unit,
    onDelete: (String) -> Unit,
) {
    ScreenScaffold(stringResource(R.string.title_records), onBack = onBack) { padding ->
        if (state.records.isEmpty()) {
            Text(
                stringResource(R.string.records_empty),
                Modifier.padding(padding).padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.records, key = { it.id }) { RecordCard(it, state.canDelete, onSetLabel, onDelete) }
            }
        }
    }
}

@Composable
private fun RecordCard(
    record: DatasetRecord,
    canDelete: Boolean,
    onSetLabel: (String, Boolean) -> Unit,
    onDelete: (String) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(record.appLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(formatDateTime(record.postedAt), style = MaterialTheme.typography.bodySmall)
            }
            if (record.anonTitle.isNotBlank()) Text(record.anonTitle, style = MaterialTheme.typography.titleSmall)
            Text(record.anonText, style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(
                    when (record.manualLabel) {
                        1 -> R.string.records_label_important
                        0 -> R.string.records_label_noise
                        else -> R.string.records_label_none
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onSetLabel(record.id, true) }, enabled = record.manualLabel != 1) {
                    Text(stringResource(R.string.label_important))
                }
                OutlinedButton(onClick = { onSetLabel(record.id, false) }, enabled = record.manualLabel != 0) {
                    Text(stringResource(R.string.label_noise))
                }
                OutlinedButton(onClick = { onDelete(record.id) }, enabled = canDelete) {
                    Text(stringResource(R.string.records_delete))
                }
            }
        }
    }
}
