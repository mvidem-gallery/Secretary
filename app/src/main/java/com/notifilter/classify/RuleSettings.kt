package com.notifilter.classify

import com.notifilter.data.AppMode
import com.notifilter.data.AppRuleDao
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject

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
)

/** Where rule settings come from. Step 5 may swap in a DataStore-backed source without touching the classifier. */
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

class DefaultRuleSettingsSource @Inject constructor(
    private val appRuleDao: AppRuleDao,
    private val keywords: KeywordsProvider,
) : RuleSettingsSource {
    override suspend fun load(): RuleSettings {
        val lists = keywords.keywords()
        return RuleSettings(
            greenKeywords = lists.green,
            redKeywords = lists.red,
            appModes = appRuleDao.getAll().associate { it.packageName to it.mode },
        )
    }
}
