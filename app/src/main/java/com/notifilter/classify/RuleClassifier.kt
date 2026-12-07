package com.notifilter.classify

import com.notifilter.anonymize.AnonymizedText
import com.notifilter.data.AppMode
import com.notifilter.data.AppStatsDao
import java.time.Clock
import java.time.Instant
import java.time.ZonedDateTime
import javax.inject.Inject

/** Static rules in the order of spec 5.2: the first match wins. */
class RuleClassifier @Inject constructor(
    private val settingsSource: RuleSettingsSource,
    private val statsDao: AppStatsDao,
    private val clock: Clock,
) : Classifier {

    override suspend fun classify(input: NotificationInput, anon: AnonymizedText): Decision {
        val s = settingsSource.load()
        val category = input.category?.lowercase()
        val mode = s.appModes[input.packageName] ?: AppMode.AUTO
        val haystack = "${input.title}\n${input.text}"

        // 1. Calls, alarms, reminders, navigation, transport.
        if (category in ALWAYS_KEEP_CATEGORIES) return keep("Категорія «$category»")
        // 2. App in "Always" mode.
        if (mode == AppMode.ALWAYS) return keep("Застосунок у режимі «Завжди»")
        // 3. Important contact.
        if (input.title.trim().lowercase() in s.importantContacts) return keep("Важливий контакт")
        // 4. Green keyword or confirmation code.
        KeywordMatcher.firstMatch(haystack, s.greenKeywords)?.let { return keep("Слово «$it»") }
        if (KeywordMatcher.looksLikeConfirmationCode(haystack)) return keep("Код підтвердження")
        // 5. App in "Remove" mode.
        if (mode == AppMode.REMOVE) return remove("Застосунок у режимі «Прибирати»")
        // 6. Red keyword.
        KeywordMatcher.firstMatch(haystack, s.redKeywords)?.let { return remove("Слово «$it»") }
        // 7. Promo / recommendation category or channel.
        if (category == "promo" || category == "recommendation") return remove("Категорія «$category»")
        val channel = input.channelId?.lowercase().orEmpty()
        if (CHANNEL_MARKERS.any { it in channel }) return remove("Канал «${input.channelId}»")
        // 8. Quiet hours.
        quietHoursSnoozeMs(s.quietHours)?.let {
            return Decision(Action.SNOOZE, null, "Тихі години", DecisionSource.RULE, true, snoozeMs = it)
        }
        // 9. Heuristic score.
        val score = HeuristicScorer.score(input, statsDao.get(input.packageName))
        if (score <= HeuristicScorer.REMOVE_THRESHOLD) {
            return Decision(Action.REMOVE, null, "Евристика: бал $score", DecisionSource.RULE, false)
        }
        // 10. Otherwise keep, unsure.
        return Decision(Action.KEEP, null, "Немає підстав прибирати", DecisionSource.RULE, false)
    }

    private fun keep(reason: String) = Decision(Action.KEEP, null, reason, DecisionSource.RULE, true)
    private fun remove(reason: String) = Decision(Action.REMOVE, null, reason, DecisionSource.RULE, true)

    /** Milliseconds until quiet hours end, or null when they are off or not active now. */
    private fun quietHoursSnoozeMs(q: QuietHours): Long? {
        if (!q.enabled || q.startMinute == q.endMinute) return null
        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(clock.millis()), clock.zone)
        val minute = now.hour * 60 + now.minute
        val inside = if (q.startMinute < q.endMinute) {
            minute in q.startMinute until q.endMinute
        } else {
            minute >= q.startMinute || minute < q.endMinute
        }
        if (!inside) return null
        val minutesLeft = (q.endMinute - minute + MINUTES_PER_DAY) % MINUTES_PER_DAY
        // Round up to the end of the current minute so we never wake up just before the window closes.
        val secondsIntoMinute = now.second + now.nano / 1_000_000_000.0
        return (minutesLeft * 60_000L - (secondsIntoMinute * 1000).toLong()).coerceAtLeast(1_000L)
    }

    private companion object {
        const val MINUTES_PER_DAY = 24 * 60
        val ALWAYS_KEEP_CATEGORIES = setOf("call", "alarm", "reminder", "navigation", "transport")
        val CHANNEL_MARKERS = listOf("promo", "marketing", "recommend")
    }
}
