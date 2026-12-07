package com.notifilter.classify

import com.notifilter.data.AppStats

/** Heuristic score from spec section 5.3. Pure function, no I/O. */
object HeuristicScorer {
    const val REMOVE_THRESHOLD = -40
    private const val MIN_SWIPE_SAMPLES = 10
    private const val BUSY_APP_LIMIT = 10

    fun score(input: NotificationInput, stats: AppStats?): Int {
        var score = 0
        val category = input.category?.lowercase()
        if (input.isFromContact && category in CONTACT_CATEGORIES) score += 40
        if (category == "promo") score -= 40
        if (stats != null) {
            if (stats.shown > 0 && stats.clicked * 2 >= stats.shown) score += 30
            if (stats.shown >= MIN_SWIPE_SAMPLES && stats.swiped * 10 >= stats.shown * 8) score -= 30
            if (stats.windowCount > BUSY_APP_LIMIT) score -= 15
            if (stats.restored > 0) score += 25
        }
        return score
    }

    private val CONTACT_CATEGORIES = setOf("msg", "email", "social")
}
