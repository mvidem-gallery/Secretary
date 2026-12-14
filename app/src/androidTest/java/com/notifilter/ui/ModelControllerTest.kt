package com.notifilter.ui

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.notifilter.data.model.ImportError
import com.notifilter.data.model.ImportResult
import com.notifilter.data.model.ModelInfo
import com.notifilter.data.model.ModelRepository
import com.notifilter.data.model.ModelStatus
import com.notifilter.ui.model.ModelSettingsScreen
import com.notifilter.ui.model.ModelUiState
import com.notifilter.ui.model.RepositoryModelController
import com.notifilter.ui.theme.NotiFilterTheme
import java.util.TimeZone
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The adapter between the Model screen and [ModelRepository], and the screen showing what it reports. */
class ModelControllerTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val uri = Uri.parse("content://models/model.zip")

    private val info = ModelInfo(
        version = "2026-12-10", trainedAt = "2026-12-10T18:40:12Z", recallImportant = 0.98,
        precisionNoise = 0.9, noiseRemovedShare = 0.7, modelThreshold = 0.12,
    )
    private val installed = ModelStatus.Installed(info, useModel = true, threshold = 0.12)

    private class FakeRepository(initial: ModelStatus) : ModelRepository {
        override val status = MutableStateFlow(initial)
        val calls = mutableListOf<String>()
        var importResult = CompletableDeferred<ImportResult>()
        var deleteSucceeds = true

        override suspend fun importModel(uri: Uri): ImportResult {
            calls += "import:$uri"
            return importResult.await()
        }

        override suspend fun deleteModel(): Boolean {
            calls += "delete"
            if (deleteSucceeds) status.value = ModelStatus.None
            return deleteSucceeds
        }

        override suspend fun setUseModel(enabled: Boolean) {
            calls += "use:$enabled"
        }

        override suspend fun setThreshold(threshold: Double?) {
            calls += "threshold:$threshold"
        }
    }

    private fun controller(repository: ModelRepository) = RepositoryModelController(
        repository,
        text = context::getString,
        scope = CoroutineScope(Dispatchers.Unconfined),
        zone = TimeZone.getTimeZone("UTC"),
    )

    private fun <T> run(block: suspend CoroutineScope.() -> T): T = runBlocking { withTimeout(5_000) { block() } }

    private suspend fun RepositoryModelController.now(): ModelUiState = state.first()

    @Test
    fun noModelIsReportedAsNone() = run {
        assertEquals(ModelUiState.None, controller(FakeRepository(ModelStatus.None)).now())
    }

    @Test
    fun installedModelIsReportedWithAReadableDate() = run {
        assertEquals(
            ModelUiState.Active("2026-12-10", "10.12.2026 18:40", recall = 0.98, threshold = 0.12f, useModel = true),
            controller(FakeRepository(installed)).now(),
        )
    }

    @Test
    fun aTrainingDateThatIsNotATimeIsShownAsItIs() = run {
        val status = installed.copy(info = info.copy(trainedAt = "v3"))
        assertEquals("v3", (controller(FakeRepository(status)).now() as ModelUiState.Active).trainedAt)
    }

    @Test
    fun importShowsProgressThenTheInstalledModel() = run {
        val repository = FakeRepository(ModelStatus.None)
        val controller = controller(repository)
        val import = launch(Dispatchers.Unconfined) { controller.import(uri) }
        assertEquals(ModelUiState.Importing, controller.now())

        repository.status.value = installed
        repository.importResult.complete(ImportResult.Imported(info))
        import.join()
        assertEquals("2026-12-10", (controller.now() as ModelUiState.Active).version)
        assertEquals(listOf("import:$uri"), repository.calls)
    }

    @Test
    fun importGoesOnWhenTheScreenThatStartedItIsClosed() = run {
        val repository = FakeRepository(ModelStatus.None)
        val controller = controller(repository)
        val screen: Job = launch(Dispatchers.Unconfined) { controller.import(uri) }
        screen.cancelAndJoin()
        assertEquals(ModelUiState.Importing, controller.now())

        repository.importResult.complete(ImportResult.Failed(ImportError.STORAGE))
        assertEquals(ModelUiState.Error::class, controller.now()::class)
    }

    @Test
    fun aSecondImportIsIgnoredWhileOneRuns() = run {
        val repository = FakeRepository(ModelStatus.None)
        val controller = controller(repository)
        val first = launch(Dispatchers.Unconfined) { controller.import(uri) }
        controller.import(uri)
        assertEquals(1, repository.calls.size)
        repository.importResult.complete(ImportResult.Imported(info))
        first.join()
    }

    @Test
    fun everyImportErrorHasItsOwnUkrainianText() = run {
        val messages = ImportError.entries.map { error ->
            val repository = FakeRepository(ModelStatus.None)
            repository.importResult.complete(ImportResult.Failed(error))
            val controller = controller(repository)
            controller.import(uri)
            (controller.now() as ModelUiState.Error).message
        }
        assertEquals(ImportError.entries.size, messages.toSet().size)
        assertEquals(true, messages.all { message -> message.any { it in 'а'..'я' } })
    }

    @Test
    fun aFailedImportKeepsTheInstalledModelAndSaysWhy() = run {
        val repository = FakeRepository(installed)
        repository.importResult.complete(ImportResult.Failed(ImportError.MISMATCH))
        val controller = controller(repository)
        controller.import(uri)
        val state = controller.now() as ModelUiState.Active
        assertEquals("2026-12-10", state.version)
        assertEquals(context.getString(com.notifilter.R.string.model_error_mismatch), state.error)

        repository.importResult = CompletableDeferred(ImportResult.Imported(info))
        controller.import(uri)
        assertEquals(null, (controller.now() as ModelUiState.Active).error)
    }

    @Test
    fun deleteSwitchAndThresholdWriteThrough() = run {
        val repository = FakeRepository(installed)
        val controller = controller(repository)
        controller.setUseModel(false)
        controller.setThreshold(0.15f)
        controller.delete()
        assertEquals(listOf("use:false", "threshold:0.15", "delete"), repository.calls)
        assertEquals(ModelUiState.None, controller.now())
    }

    @Test
    fun aFailedDeleteSaysSo() = run {
        val repository = FakeRepository(installed)
        repository.deleteSucceeds = false
        val controller = controller(repository)
        controller.delete()
        assertEquals(
            context.getString(com.notifilter.R.string.model_delete_failed),
            (controller.now() as ModelUiState.Active).error,
        )
    }

    @Test
    fun theScreenShowsTheRepositoryErrorNextToTheOldModel() {
        val repository = FakeRepository(installed)
        repository.importResult.complete(ImportResult.Failed(ImportError.INCOMPLETE))
        val controller = controller(repository)
        val state = run {
            controller.import(uri)
            controller.now()
        }
        compose.setContent { NotiFilterTheme { ModelSettingsScreen(state, {}, {}, {}, {}) } }
        compose.onNodeWithText(context.getString(com.notifilter.R.string.model_error_incomplete)).assertIsDisplayed()
        compose.onNodeWithText("2026-12-10").assertIsDisplayed()
        compose.onNodeWithTag("model_delete").assertExists()
    }
}
