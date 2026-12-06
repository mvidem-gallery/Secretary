package com.notifilter.ui.state

import android.content.Context
import androidx.core.content.edit
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject
import javax.inject.Singleton

enum class FilterProfile(val id: String) {
    MINIMAL_NOISE("minimal_noise"),
    BALANCED("balanced"),
    MESSENGERS_ONLY("messengers_only"),
    ;

    companion object {
        fun fromId(id: String?): FilterProfile = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

/**
 * UI-only state: whether onboarding was completed and which profile the user picked.
 * Applying a profile's starting app modes and threshold is Backend work (see .agents/frontend/requests).
 */
@Singleton
class UiPrefs @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("ui_state", Context.MODE_PRIVATE)

    private val _onboardingDone = MutableStateFlow(prefs.getBoolean(KEY_DONE, false))
    val onboardingDone: StateFlow<Boolean> = _onboardingDone.asStateFlow()

    private val _profile = MutableStateFlow(FilterProfile.fromId(prefs.getString(KEY_PROFILE, null)))
    val profile: StateFlow<FilterProfile> = _profile.asStateFlow()

    fun completeOnboarding(profile: FilterProfile) {
        prefs.edit {
            putString(KEY_PROFILE, profile.id)
            putBoolean(KEY_DONE, true)
        }
        _profile.value = profile
        _onboardingDone.value = true
    }

    private companion object {
        const val KEY_DONE = "onboarding_done"
        const val KEY_PROFILE = "profile"
    }
}

const val DATASET_TARGET = 350

data class DatasetProgressUi(val uniqueCount: Int, val target: Int = DATASET_TARGET, val labeled: Boolean = false) {
    val ready: Boolean get() = uniqueCount >= target
}

/** Dataset progress as the UI needs it. The real source is Backend's dataset package (plan step 4/6). */
fun interface DatasetProgressSource {
    fun observe(): Flow<DatasetProgressUi>
}

/** Stand-in until the dataset repository exists: always 0 / 350. */
class StubDatasetProgressSource @Inject constructor() : DatasetProgressSource {
    override fun observe(): Flow<DatasetProgressUi> = flowOf(DatasetProgressUi(uniqueCount = 0))
}

@Module
@InstallIn(SingletonComponent::class)
abstract class UiBindingsModule {
    @Binds abstract fun datasetProgress(impl: StubDatasetProgressSource): DatasetProgressSource
}
