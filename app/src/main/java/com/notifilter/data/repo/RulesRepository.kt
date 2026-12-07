package com.notifilter.data.repo

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.notifilter.classify.KeywordLists
import com.notifilter.classify.KeywordsProvider
import com.notifilter.classify.QuietHours
import com.notifilter.classify.RuleSettings
import com.notifilter.classify.RuleSettingsSource
import com.notifilter.data.AppMode
import com.notifilter.data.AppRule
import com.notifilter.data.AppRuleDao
import com.notifilter.data.AppStatsDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

enum class KeywordGroup { GREEN, RED }

/** One row of the rules screen: an app that sent notifications (or got a profile mode) and its mode. */
data class AppRuleItem(val packageName: String, val appLabel: String, val mode: AppMode)

/** Everything the rules screen reads and writes (spec 8.4) plus the remove-action setting (8.6). */
interface RulesSource {
    /** Apps from app_stats plus apps that only have a rule, sorted by label. Apps without a rule are AUTO. */
    fun observeApps(): Flow<List<AppRuleItem>>
    fun observeSettings(): Flow<RuleSettings>
    fun observeRemoveThreshold(): Flow<Float>

    suspend fun setAppMode(packageName: String, mode: AppMode)
    suspend fun addKeyword(group: KeywordGroup, word: String)
    suspend fun removeKeyword(group: KeywordGroup, word: String)
    suspend fun resetKeywords()
    suspend fun addImportantContact(name: String)
    suspend fun removeImportantContact(name: String)
    suspend fun setQuietHours(quietHours: QuietHours)

    /** null = cancel removed notifications; otherwise snooze them for this many minutes. */
    suspend fun setRemoveSnoozeMinutes(minutes: Int?)

    /** Server removal threshold, kept within 0.70..0.95. Used by the model classifier in step 7. */
    suspend fun setRemoveThreshold(value: Float)

    /** Master switch (spec 8.2). Off: the pipeline keeps everything but still records the dataset. Default on. */
    suspend fun setFilterEnabled(enabled: Boolean)
}

/**
 * DataStore holds keywords, contacts, quiet hours and the remove action; app modes live in Room (`app_rules`).
 * Also the [RuleSettingsSource] of the classifier, so the screen and the pipeline never disagree.
 */
@Singleton
class RulesRepository @Inject constructor(
    private val store: DataStore<Preferences>,
    private val ruleDao: AppRuleDao,
    private val statsDao: AppStatsDao,
    private val defaults: KeywordsProvider,
) : RulesSource, RuleSettingsSource {

    override fun observeApps(): Flow<List<AppRuleItem>> =
        combine(statsDao.observeAll(), ruleDao.observeAll()) { stats, rules ->
            val modes = rules.associate { it.packageName to it.mode }
            val seen = stats.map { AppRuleItem(it.packageName, it.appLabel, modes[it.packageName] ?: AppMode.AUTO) }
            val seenPackages = stats.mapTo(HashSet()) { it.packageName }
            val ruleOnly = rules.filter { it.packageName !in seenPackages }
                .map { AppRuleItem(it.packageName, it.packageName, it.mode) }
            (seen + ruleOnly).sortedBy { it.appLabel.lowercase() }
        }

    override fun observeSettings(): Flow<RuleSettings> =
        combine(store.data, ruleDao.observeAll()) { prefs, rules ->
            val lists = defaults.keywords()
            RuleSettings(
                greenKeywords = prefs[GREEN]?.let(::decodeList) ?: lists.green,
                redKeywords = prefs[RED]?.let(::decodeList) ?: lists.red,
                appModes = rules.associate { it.packageName to it.mode },
                importantContacts = prefs[CONTACTS] ?: emptySet(),
                quietHours = QuietHours(
                    enabled = prefs[QUIET_ON] ?: false,
                    startMinute = prefs[QUIET_START] ?: DEFAULT_QUIET_START,
                    endMinute = prefs[QUIET_END] ?: DEFAULT_QUIET_END,
                ),
                removeSnoozeMinutes = prefs[SNOOZE_MIN]?.takeIf { it > 0 },
                filterEnabled = prefs[FILTER_ON] ?: true,
            )
        }

    override suspend fun load(): RuleSettings = observeSettings().first()

    override fun observeRemoveThreshold(): Flow<Float> = store.data.map { it[THRESHOLD] ?: DEFAULT_THRESHOLD }

    override suspend fun setAppMode(packageName: String, mode: AppMode) = ruleDao.upsert(AppRule(packageName, mode))

    override suspend fun addKeyword(group: KeywordGroup, word: String) {
        val normalized = word.trim().lowercase()
        if (normalized.isEmpty()) return
        editKeywords(group) { if (normalized in it) it else it + normalized }
    }

    override suspend fun removeKeyword(group: KeywordGroup, word: String) {
        val normalized = word.trim().lowercase()
        editKeywords(group) { list -> list.filterNot { it.lowercase() == normalized } }
    }

    override suspend fun resetKeywords() {
        store.edit {
            it.remove(GREEN)
            it.remove(RED)
        }
    }

    override suspend fun addImportantContact(name: String) {
        val normalized = name.trim().lowercase()
        if (normalized.isEmpty()) return
        store.edit { it[CONTACTS] = (it[CONTACTS] ?: emptySet()) + normalized }
    }

    override suspend fun removeImportantContact(name: String) {
        val normalized = name.trim().lowercase()
        store.edit { it[CONTACTS] = (it[CONTACTS] ?: emptySet()) - normalized }
    }

    override suspend fun setQuietHours(quietHours: QuietHours) {
        store.edit {
            it[QUIET_ON] = quietHours.enabled
            it[QUIET_START] = quietHours.startMinute.coerceIn(0, MINUTES_PER_DAY - 1)
            it[QUIET_END] = quietHours.endMinute.coerceIn(0, MINUTES_PER_DAY - 1)
        }
    }

    override suspend fun setRemoveSnoozeMinutes(minutes: Int?) {
        store.edit {
            if (minutes == null || minutes <= 0) it.remove(SNOOZE_MIN) else it[SNOOZE_MIN] = minutes
        }
    }

    override suspend fun setRemoveThreshold(value: Float) {
        store.edit { it[THRESHOLD] = value.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD) }
    }

    override suspend fun setFilterEnabled(enabled: Boolean) {
        store.edit { it[FILTER_ON] = enabled }
    }

    private suspend fun editKeywords(group: KeywordGroup, change: (List<String>) -> List<String>) {
        val defaultLists: KeywordLists = defaults.keywords()
        store.edit { prefs ->
            val key = if (group == KeywordGroup.GREEN) GREEN else RED
            val current = prefs[key]?.let(::decodeList) ?: if (group == KeywordGroup.GREEN) defaultLists.green else defaultLists.red
            prefs[key] = json.encodeToString(listSerializer, change(current))
        }
    }

    private fun decodeList(text: String): List<String> =
        runCatching { json.decodeFromString(listSerializer, text) }.getOrDefault(emptyList())

    companion object {
        const val DEFAULT_THRESHOLD = 0.85f
        const val MIN_THRESHOLD = 0.70f
        const val MAX_THRESHOLD = 0.95f
        private const val MINUTES_PER_DAY = 24 * 60
        private const val DEFAULT_QUIET_START = 22 * 60
        private const val DEFAULT_QUIET_END = 7 * 60

        private val json = Json
        private val listSerializer = ListSerializer(String.serializer())
        private val GREEN = stringPreferencesKey("keywords_green")
        private val RED = stringPreferencesKey("keywords_red")
        private val CONTACTS = stringSetPreferencesKey("important_contacts")
        private val QUIET_ON = booleanPreferencesKey("quiet_enabled")
        private val QUIET_START = intPreferencesKey("quiet_start")
        private val QUIET_END = intPreferencesKey("quiet_end")
        private val SNOOZE_MIN = intPreferencesKey("remove_snooze_minutes")
        private val FILTER_ON = booleanPreferencesKey("filter_enabled")
        private val THRESHOLD = floatPreferencesKey("remove_threshold")
    }
}
