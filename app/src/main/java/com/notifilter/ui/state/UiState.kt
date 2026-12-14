package com.notifilter.ui.state

import android.content.Context
import androidx.core.content.edit
import com.notifilter.data.DatasetDao
import com.notifilter.data.DatasetRecord
import com.notifilter.data.repo.AppSettingsRepository
import com.notifilter.dataset.DatasetAdmin
import com.notifilter.dataset.DatasetRepository
import com.notifilter.dataset.RoomDatasetProgressSource
import java.time.Clock
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

/** The one dataset target (spec 7.3): the UI never states the number itself. */
const val DATASET_TARGET = AppSettingsRepository.DATASET_TARGET

data class DatasetProgressUi(val uniqueCount: Int, val target: Int = DATASET_TARGET, val labeled: Boolean = false) {
    val ready: Boolean get() = uniqueCount >= target
}

/** Dataset progress as the UI needs it. The real source is Backend's dataset package (plan step 4/6). */
fun interface DatasetProgressSource {
    fun observe(): Flow<DatasetProgressUi>
}

/**
 * What the dataset screen and the record list need beyond Backend's labeling and export sources (spec 8.5).
 * Listing and relabeling use the existing dataset package; delete and clear go through Backend's [DatasetAdmin].
 */
interface DatasetBrowseSource {
    suspend fun records(): List<DatasetRecord>
    suspend fun setLabel(id: String, important: Boolean): Boolean
    val canDelete: Boolean
    suspend fun delete(id: String): Boolean
    suspend fun clear(): Boolean
}

class DaoDatasetBrowseSource @Inject constructor(
    private val dao: DatasetDao,
    private val dataset: DatasetRepository,
    private val admin: DatasetAdmin,
    private val clock: Clock,
) : DatasetBrowseSource {
    override suspend fun records(): List<DatasetRecord> = dao.getAll().sortedByDescending { it.postedAt }
    override suspend fun setLabel(id: String, important: Boolean): Boolean = dataset.setManualLabel(id, important, clock.millis())
    override val canDelete: Boolean = true
    override suspend fun delete(id: String): Boolean = admin.delete(id)
    override suspend fun clear(): Boolean = admin.clear()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class UiBindingsModule {
    @Binds abstract fun datasetProgress(impl: RoomDatasetProgressSource): DatasetProgressSource
    @Binds abstract fun datasetBrowse(impl: DaoDatasetBrowseSource): DatasetBrowseSource
}
