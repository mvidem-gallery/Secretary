package com.notifilter.ui.model

import android.content.Context
import android.net.Uri
import com.notifilter.R
import com.notifilter.data.model.ImportError
import com.notifilter.data.model.ImportResult
import com.notifilter.data.model.ModelRepository
import com.notifilter.data.model.ModelStatus
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What the UI needs from the model store. Failures are reported through [state], not thrown. An import or delete
 * goes on when the caller is cancelled (the Model screen was closed).
 */
interface ModelController {
    val state: Flow<ModelUiState>
    suspend fun import(uri: Uri)
    suspend fun delete()
    suspend fun setUseModel(use: Boolean)
    suspend fun setThreshold(threshold: Float)
}

/**
 * [ModelController] over [ModelRepository]. The repository knows what is installed; this class adds what only the
 * screens need: that an import is running, and why the last import or delete failed.
 */
class RepositoryModelController(
    private val repository: ModelRepository,
    private val text: (Int) -> String,
    private val scope: CoroutineScope,
    private val zone: TimeZone,
) : ModelController {
    private data class Work(
        val importing: Boolean = false,
        val importError: String? = null,
        val deleteError: String? = null,
    )

    private val work = MutableStateFlow(Work())

    override val state: Flow<ModelUiState> = combine(repository.status, work) { status, now ->
        when {
            now.importing -> ModelUiState.Importing
            status is ModelStatus.Installed -> active(status, now.importError ?: now.deleteError)
            now.importError != null -> ModelUiState.Error(now.importError)
            else -> ModelUiState.None
        }
    }

    override suspend fun import(uri: Uri) {
        if (work.getAndUpdate { Work(importing = true) }.importing) return
        scope.launch {
            var error: String? = null
            try {
                val result = repository.importModel(uri)
                if (result is ImportResult.Failed) error = text(message(result.error))
            } finally {
                work.value = Work(importError = error)
            }
        }.join()
    }

    override suspend fun delete() {
        scope.launch {
            work.update { it.copy(importError = null, deleteError = null) }
            if (!repository.deleteModel()) work.update { it.copy(deleteError = text(R.string.model_delete_failed)) }
        }.join()
    }

    override suspend fun setUseModel(use: Boolean) = repository.setUseModel(use)

    /** The slider is continuous; the screen shows two decimals, so two decimals are stored. */
    override suspend fun setThreshold(threshold: Float) =
        repository.setThreshold((threshold * 100).roundToInt() / 100.0)

    private fun active(status: ModelStatus.Installed, error: String?) = ModelUiState.Active(
        version = status.info.version,
        trainedAt = readable(status.info.trainedAt),
        recall = status.info.recallImportant,
        threshold = status.threshold.toFloat(),
        useModel = status.useModel,
        error = error,
    )

    /** `2026-12-10T18:40:12Z` as `10.12.2026 18:40` in [zone]; anything else (a bare version) as it is. */
    private fun readable(trainedAt: String): String {
        val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val shown = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.ROOT).apply { timeZone = zone }
        return try {
            parser.parse(trainedAt)?.let(shown::format) ?: trainedAt
        } catch (e: ParseException) {
            trainedAt
        }
    }

    private fun message(error: ImportError): Int = when (error) {
        ImportError.UNREADABLE -> R.string.model_error_unreadable
        ImportError.INCOMPLETE -> R.string.model_error_incomplete
        ImportError.UNSUPPORTED -> R.string.model_error_unsupported
        ImportError.ENCODER_FAILED -> R.string.model_error_encoder_failed
        ImportError.MISMATCH -> R.string.model_error_mismatch
        ImportError.STORAGE -> R.string.model_error_storage
    }
}

@Module
@InstallIn(SingletonComponent::class)
object ModelControllerModule {
    /** A singleton, so that Home and the Model screen see the same state. */
    @Provides
    @Singleton
    fun modelController(@ApplicationContext context: Context, repository: ModelRepository): ModelController =
        RepositoryModelController(
            repository,
            text = context::getString,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            zone = TimeZone.getDefault(),
        )
}
