package com.notifilter.classify

import com.notifilter.data.AppMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Quiet hours as minutes after local midnight. A window with start > end crosses midnight. */
data class QuietHours(val enabled: Boolean, val startMinute: Int, val endMinute: Int)

data class RuleSettings(
    val greenKeywords: List<String>,
    val redKeywords: List<String>,
    val appModes: Map<String, AppMode> = emptyMap(),
    /** Lower-cased sender names (notification titles) marked as important contacts. */
    val importantContacts: Set<String> = emptySet(),
    val quietHours: QuietHours = QuietHours(false, 22 * 60, 7 * 60),
    /** null = cancel the notification; otherwise snooze removed notifications for this many minutes. */
    val removeSnoozeMinutes: Int? = null,
    /** Master switch: false = keep everything, no journal rows, dataset still recorded. */
    val filterEnabled: Boolean = true,
)

/** Where rule settings come from. Implemented by [com.notifilter.data.repo.RulesRepository] (DataStore + Room). */
fun interface RuleSettingsSource {
    suspend fun load(): RuleSettings
}

@Serializable
data class KeywordLists(val green: List<String>, val red: List<String>) {
    companion object {
        private val lenient = Json { ignoreUnknownKeys = true }

        fun parse(json: String): KeywordLists = lenient.decodeFromString(serializer(), json)
    }
}

/** Reads res/raw/default_keywords.json; implemented over Context in the DI module. */
fun interface KeywordsProvider {
    fun keywords(): KeywordLists
}
