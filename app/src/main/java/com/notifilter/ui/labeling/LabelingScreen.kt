package com.notifilter.ui.labeling

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.notifilter.R
import com.notifilter.dataset.LabelingCard
import com.notifilter.dataset.LabelingSource
import com.notifilter.dataset.LabelingState
import com.notifilter.ui.common.ScreenScaffold
import com.notifilter.ui.common.formatDateTime
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs

@HiltViewModel
class LabelingViewModel @Inject constructor(private val source: LabelingSource) : ViewModel() {
    /** null until the first emission, so "Готово" does not flash while loading. */
    val state: StateFlow<LabelingState?> =
        source.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun label(id: String, important: Boolean) {
        viewModelScope.launch { source.label(id, important) }
    }

    fun skip(id: String) = source.skip(id)

    fun undo() {
        viewModelScope.launch { source.undoLast() }
    }

    fun nextBatch() {
        viewModelScope.launch { source.startNextBatch() }
    }
}

@Composable
fun LabelingRoute(onBack: () -> Unit, onExport: () -> Unit, viewModel: LabelingViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    state?.let {
        LabelingScreen(
            state = it,
            onLabel = viewModel::label,
            onSkip = viewModel::skip,
            onUndo = viewModel::undo,
            onNextBatch = viewModel::nextBatch,
            onExport = onExport,
            onBack = onBack,
        )
    }
}

@Composable
fun LabelingScreen(
    state: LabelingState,
    onLabel: (id: String, important: Boolean) -> Unit,
    onSkip: (String) -> Unit,
    onUndo: () -> Unit,
    onNextBatch: () -> Unit,
    onExport: () -> Unit,
    onBack: () -> Unit,
) {
    ScreenScaffold(stringResource(R.string.title_labeling), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val card = state.current
            if (card == null) {
                DoneContent(state, onNextBatch, onExport, onUndo)
            } else {
                Text(
                    stringResource(R.string.label_progress, state.labeled, state.target),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("label_progress"),
                )
                LinearProgressIndicator(
                    progress = { (state.labeled.toFloat() / state.target.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
                SwipeCard(card) { important -> onLabel(card.id, important) }
                Text(
                    stringResource(R.string.label_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { onLabel(card.id, false) }, Modifier.weight(1f).testTag("btn_noise")) {
                        Text(stringResource(R.string.label_noise))
                    }
                    Button(onClick = { onLabel(card.id, true) }, Modifier.weight(1f).testTag("btn_important")) {
                        Text(stringResource(R.string.label_important))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onSkip(card.id) }, Modifier.weight(1f).testTag("btn_skip")) {
                        Text(stringResource(R.string.label_skip))
                    }
                    OutlinedButton(onClick = onUndo, Modifier.weight(1f).testTag("btn_undo"), enabled = state.canUndo) {
                        Text(stringResource(R.string.label_undo))
                    }
                }
            }
        }
    }
}

private val SWIPE_THRESHOLD = 120.dp

/** Right = important, left = noise. A short drag springs back. */
@Composable
private fun SwipeCard(card: LabelingCard, onDecision: (important: Boolean) -> Unit) {
    val offset = remember(card.id) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val threshold = with(LocalDensity.current) { SWIPE_THRESHOLD.toPx() }
    val pull = (offset.value / threshold).coerceIn(-1f, 1f)
    val container = when {
        pull > 0.1f -> MaterialTheme.colorScheme.primaryContainer
        pull < -0.1f -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("label_card")
            .graphicsLayer {
                translationX = offset.value
                rotationZ = offset.value / 60f
            }
            .pointerInput(card.id) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            val x = offset.value
                            if (abs(x) >= threshold) onDecision(x > 0) else offset.animateTo(0f)
                        }
                    },
                    onDragCancel = { scope.launch { offset.animateTo(0f) } },
                ) { change, dragAmount ->
                    change.consume()
                    scope.launch { offset.snapTo(offset.value + dragAmount) }
                }
            },
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(card.appLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(formatDateTime(card.postedAt), style = MaterialTheme.typography.bodySmall)
            }
            if (card.title.isNotBlank()) Text(card.title, style = MaterialTheme.typography.titleMedium)
            Text(card.text, style = MaterialTheme.typography.bodyLarge)
            val decision = stringResource(
                when (card.ruleDecision) {
                    "KEEP" -> R.string.label_rule_keep
                    "REMOVE" -> R.string.label_rule_remove
                    else -> R.string.label_rule_snooze
                },
            )
            Text(
                stringResource(R.string.label_rule_reason, decision, card.ruleReason),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (card.doubtful) {
                Text(stringResource(R.string.label_doubtful), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
            }
        }
    }
}

@Composable
private fun DoneContent(state: LabelingState, onNextBatch: () -> Unit, onExport: () -> Unit, onUndo: () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("label_done"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.label_done_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.label_progress, state.labeled, state.target))
        Text(stringResource(R.string.label_done_stats, state.important, state.noise), style = MaterialTheme.typography.titleMedium)
        if (state.remaining == 0 && state.labeled < state.target) {
            Text(stringResource(R.string.label_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(stringResource(R.string.label_done_server), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onExport, Modifier.fillMaxWidth()) { Text(stringResource(R.string.label_export)) }
        if (state.remaining > 0) {
            OutlinedButton(onClick = onNextBatch, Modifier.fillMaxWidth()) { Text(stringResource(R.string.label_next_batch)) }
        }
        if (state.canUndo) {
            OutlinedButton(onClick = onUndo, Modifier.fillMaxWidth().testTag("btn_undo")) { Text(stringResource(R.string.label_undo)) }
        }
    }
}
