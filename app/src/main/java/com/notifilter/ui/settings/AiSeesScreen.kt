package com.notifilter.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
import com.notifilter.ui.common.ScreenScaffold
import com.notifilter.ui.common.SectionCard
import com.notifilter.ui.state.DatasetBrowseSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One anonymized record, exactly the text the server would receive. */
data class AiExample(val appLabel: String, val title: String, val text: String)

data class AiSeesUiState(val examples: List<AiExample> = emptyList(), val loaded: Boolean = false)

@HiltViewModel
class AiSeesViewModel @Inject constructor(private val source: DatasetBrowseSource) : ViewModel() {
    private val _state = MutableStateFlow(AiSeesUiState())
    val state: StateFlow<AiSeesUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            // Sensitive and unsafe rows are never sent to the server, so they are never shown as an example either.
            val examples = source.records()
                .filter { !it.sensitive && !it.unsafe }
                .take(EXAMPLES)
                .map { AiExample(it.appLabel, it.anonTitle, it.anonText) }
            _state.value = AiSeesUiState(examples, loaded = true)
        }
    }

    private companion object {
        const val EXAMPLES = 5
    }
}

/** Spec 11, "Що бачить ШІ": a few anonymized records from the dataset. */
@Composable
fun AiSeesRoute(onBack: () -> Unit, viewModel: AiSeesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AiSeesScreen(state, onBack)
}

@Composable
fun AiSeesScreen(state: AiSeesUiState, onBack: () -> Unit) {
    ScreenScaffold(stringResource(R.string.title_ai_sees), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.ai_sees_intro), style = MaterialTheme.typography.bodyMedium)
            if (state.loaded && state.examples.isEmpty()) {
                Text(
                    stringResource(R.string.ai_sees_empty),
                    Modifier.testTag("ai_sees_empty"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.examples.forEachIndexed { i, ex ->
                SectionCard(stringResource(R.string.ai_sees_example, i + 1, ex.appLabel), Modifier.testTag("ai_example")) {
                    Text(ex.title, style = MaterialTheme.typography.bodyLarge)
                    Text(ex.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
