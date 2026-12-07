package com.notifilter.pipeline

import com.notifilter.data.repo.DailyCounters
import com.notifilter.data.repo.DayCounts
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

class FakeCounters : DailyCounters {
    val state = MutableStateFlow(DayCounts())
    var fail = false
    override suspend fun increment(outcome: PipelineOutcome) {
        if (fail) error("store down")
        val s = state.value
        state.value = when (outcome) {
            PipelineOutcome.KEPT -> s.copy(kept = s.kept + 1)
            PipelineOutcome.REMOVED -> s.copy(removed = s.removed + 1)
            PipelineOutcome.SNOOZED -> s.copy(snoozed = s.snoozed + 1)
            PipelineOutcome.SKIPPED -> s
        }
    }
    override fun observeToday(): Flow<DayCounts> = state
}
