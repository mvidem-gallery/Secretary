package com.notifilter.data.repo

import com.notifilter.anonymize.SensitiveApps
import com.notifilter.data.AppMode
import com.notifilter.data.AppRule
import com.notifilter.data.AppRuleDao
import com.notifilter.data.AppStatsDao
import com.notifilter.ui.state.FilterProfile
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject

/** Package lists the profiles work from (res/raw/profile_apps.json). */
@Serializable
data class ProfileApps(val messengers: List<String> = emptyList(), val noisy: List<String> = emptyList()) {
    companion object {
        private val lenient = Json { ignoreUnknownKeys = true }
        fun parse(text: String): ProfileApps = lenient.decodeFromString(serializer(), text)
    }
}

fun interface ProfileAppsProvider {
    fun apps(): ProfileApps
}

/** Applies an onboarding profile (spec 8.1 step 4): starting app modes and the server removal threshold. */
interface ProfileApplier {
    suspend fun apply(profile: FilterProfile)
}

/**
 * - Minimal noise: messengers always, known noisy apps removed; low threshold (removes more).
 * - Balanced: messengers always, everything else auto.
 * - Messengers only: messengers always, banks/SMS/phone always (never lose a code or a call), every other app
 *   already seen is removed, known noisy apps removed too.
 * Only the listed apps are touched; modes the user chose for other apps stay.
 */
class RulesProfileApplier @Inject constructor(
    private val ruleDao: AppRuleDao,
    private val statsDao: AppStatsDao,
    private val rules: RulesSource,
    private val apps: ProfileAppsProvider,
    private val sensitiveApps: SensitiveApps,
) : ProfileApplier {
    override suspend fun apply(profile: FilterProfile) {
        val lists = apps.apps()
        val modes = LinkedHashMap<String, AppMode>()
        when (profile) {
            FilterProfile.BALANCED -> lists.messengers.forEach { modes[it] = AppMode.ALWAYS }
            FilterProfile.MINIMAL_NOISE -> {
                lists.noisy.forEach { modes[it] = AppMode.REMOVE }
                lists.messengers.forEach { modes[it] = AppMode.ALWAYS }
            }
            FilterProfile.MESSENGERS_ONLY -> {
                statsDao.observeAll().first().forEach { modes[it.packageName] = AppMode.REMOVE }
                lists.noisy.forEach { modes[it] = AppMode.REMOVE }
                sensitiveApps.all().forEach { modes[it] = AppMode.ALWAYS }
                lists.messengers.forEach { modes[it] = AppMode.ALWAYS }
            }
        }
        ruleDao.upsertAll(modes.map { (pkg, mode) -> AppRule(pkg, mode) })
        rules.setRemoveThreshold(thresholdFor(profile))
    }

    companion object {
        fun thresholdFor(profile: FilterProfile): Float = when (profile) {
            FilterProfile.MINIMAL_NOISE -> 0.75f
            FilterProfile.BALANCED -> RulesRepository.DEFAULT_THRESHOLD
            FilterProfile.MESSENGERS_ONLY -> 0.70f
        }
    }
}
