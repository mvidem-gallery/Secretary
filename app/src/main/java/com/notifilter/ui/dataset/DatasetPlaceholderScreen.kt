package com.notifilter.ui.dataset

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.notifilter.R
import com.notifilter.ui.common.ScreenScaffold
import com.notifilter.ui.state.DatasetProgressSource
import com.notifilter.ui.state.DatasetProgressUi
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class DatasetViewModel @Inject constructor(source: DatasetProgressSource) : ViewModel() {
    val progress: StateFlow<DatasetProgressUi> =
        source.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DatasetProgressUi(0))
}

/** Placeholder for spec 8.5 and the labeling flow (plan step 6). */
@Composable
fun DatasetPlaceholderRoute(onBack: () -> Unit, viewModel: DatasetViewModel = hiltViewModel()) {
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    ScreenScaffold(stringResource(R.string.title_dataset), onBack = onBack) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.dataset_collected, progress.uniqueCount, progress.target), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.dataset_placeholder), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
