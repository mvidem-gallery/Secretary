package com.notifilter.dataset

import com.notifilter.data.DatasetRecord

/** The label of a DatasetRow (contract 10.2): value, source and weight. */
data class ResolvedLabel(val label: Int, val source: String, val weight: Double)

/** Export priority from spec 7.2: manual, then rule, then behaviour. */
object LabelResolver {
    const val MANUAL = "manual"
    const val WEIGHT_MANUAL = 1.0
    const val WEIGHT_RULE = 0.6
    const val WEIGHT_BEHAVIOR = 0.4

    fun resolve(record: DatasetRecord): ResolvedLabel? {
        record.manualLabel?.let { return ResolvedLabel(it, MANUAL, WEIGHT_MANUAL) }
        val weak = record.weakLabel ?: return null
        return when (val source = record.weakLabelSource) {
            WeakLabelSource.RULE -> ResolvedLabel(weak, source, WEIGHT_RULE)
            WeakLabelSource.CLICK, WeakLabelSource.SWIPE -> ResolvedLabel(weak, source, WEIGHT_BEHAVIOR)
            else -> null
        }
    }
}
