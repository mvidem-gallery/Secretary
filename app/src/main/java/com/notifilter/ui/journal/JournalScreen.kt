package com.notifilter.ui.journal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.notifilter.R
import com.notifilter.classify.Action
import com.notifilter.data.JournalEntry
import com.notifilter.data.repo.JournalSource
import com.notifilter.ui.common.ScreenScaffold
import com.notifilter.ui.common.formatMinute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject

data class DayGroup(val date: LocalDate, val entries: List<JournalEntry>)

data class JournalUiState(
    val groups: List<DayGroup> = emptyList(),
    val apps: List<Pair<String, String>> = emptyList(), // package to label
    val query: String = "",
    val appFilter: String? = null,
    val isEmpty: Boolean = true,
)

/** Pure grouping/filter logic, kept out of the ViewModel so it is unit-testable. */
fun buildJournalState(
    entries: List<JournalEntry>,
    query: String,
    appFilter: String?,
    clock: Clock,
): JournalUiState {
    val q = query.trim().lowercase()
    val filtered = entries.filter { e ->
        (appFilter == null || e.packageName == appFilter) &&
            (q.isEmpty() || listOf(e.appLabel, e.title, e.text, e.reason).any { it.lowercase().contains(q) })
    }
    val groups = filtered
        .groupBy { Instant.ofEpochMilli(it.postedAt).atZone(clock.zone).toLocalDate() }
        .map { (date, list) -> DayGroup(date, list.sortedByDescending { it.postedAt }) }
        .sortedByDescending { it.date }
    val apps = entries.map { it.packageName to it.appLabel }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
    return JournalUiState(groups, apps, query, appFilter, isEmpty = entries.isEmpty())
}

@HiltViewModel
class JournalViewModel @Inject constructor(
    private val journal: JournalSource,
    private val clock: Clock,
) : ViewModel() {
    private val query = MutableStateFlow("")
    private val appFilter = MutableStateFlow<String?>(null)

    val state: StateFlow<JournalUiState> =
        combine(journal.observe(), query, appFilter) { entries, q, app -> buildJournalState(entries, q, app, clock) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JournalUiState())

    val today: LocalDate get() = LocalDate.now(clock)

    fun setQuery(value: String) = query.update { value }
    fun setAppFilter(value: String?) = appFilter.update { value }

    fun alwaysKeep(packageName: String) {
        viewModelScope.launch { journal.alwaysKeep(packageName) }
    }

    fun restore(id: Long) {
        viewModelScope.launch { journal.restore(id) }
    }

    fun markNoise(id: Long) {
        viewModelScope.launch { journal.markNoise(id) }
    }
}

@Composable
fun JournalRoute(viewModel: JournalViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    JournalScreen(
        state = state,
        today = viewModel.today,
        onQuery = viewModel::setQuery,
        onAppFilter = viewModel::setAppFilter,
        onAlwaysKeep = viewModel::alwaysKeep,
        onRestore = viewModel::restore,
        onNoise = viewModel::markNoise,
    )
}

@Composable
fun JournalScreen(
    state: JournalUiState,
    today: LocalDate,
    onQuery: (String) -> Unit,
    onAppFilter: (String?) -> Unit,
    onAlwaysKeep: (String) -> Unit,
    onRestore: (Long) -> Unit = {},
    onNoise: (Long) -> Unit = {},
) {
    ScreenScaffold(stringResource(R.string.title_journal)) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = onQuery,
                label = { Text(stringResource(R.string.journal_search)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            AppFilter(state, onAppFilter)
            when {
                state.isEmpty -> Message(R.string.journal_empty)
                state.groups.isEmpty() -> Message(R.string.journal_nothing_found)
                else -> LazyColumn(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.groups.forEach { group ->
                        item(key = "h-${group.date}") {
                            Text(dayTitle(group.date, today), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        items(group.entries, key = { it.id }) { entry -> JournalRow(entry, onAlwaysKeep, onRestore, onNoise) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(text: Int) {
    Box(Modifier.fillMaxSize().padding(24.dp)) {
        Text(stringResource(text), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AppFilter(state: JournalUiState, onAppFilter: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val selectedLabel = state.apps.firstOrNull { it.first == state.appFilter }?.second ?: stringResource(R.string.journal_all_apps)
    Box(Modifier.padding(horizontal = 16.dp)) {
        FilterChip(selected = state.appFilter != null, onClick = { open = true }, label = { Text(selectedLabel) })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.journal_all_apps)) }, onClick = { onAppFilter(null); open = false })
            state.apps.forEach { (pkg, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { onAppFilter(pkg); open = false })
            }
        }
    }
}

@Composable
private fun dayTitle(date: LocalDate, today: LocalDate): String = when (date) {
    today -> stringResource(R.string.journal_today)
    today.minusDays(1) -> stringResource(R.string.journal_yesterday)
    else -> "%02d.%02d.%d".format(date.dayOfMonth, date.monthValue, date.year)
}

@Composable
private fun JournalRow(
    entry: JournalEntry,
    onAlwaysKeep: (String) -> Unit,
    onRestore: (Long) -> Unit,
    onNoise: (Long) -> Unit,
) {
    val time = remember(entry.postedAt) {
        val t = Instant.ofEpochMilli(entry.postedAt).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
        formatMinute(t.hour * 60 + t.minute)
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(entry.appLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(
                    if (entry.action == Action.SNOOZE) "$time · ${stringResource(R.string.journal_snoozed_mark)}" else time,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Text(entry.title, style = MaterialTheme.typography.titleSmall)
            Text(entry.text, style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.journal_reason, entry.reason),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onRestore(entry.id) }) { Text(stringResource(R.string.action_restore)) }
                OutlinedButton(onClick = { onNoise(entry.id) }) { Text(stringResource(R.string.action_is_noise)) }
            }
            TextButton(onClick = { onAlwaysKeep(entry.packageName) }) { Text(stringResource(R.string.action_always_keep)) }
        }
    }
}
