package com.notifilter.data.model

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import com.notifilter.data.log.AppLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/** What the screens show about an installed model. */
data class ModelInfo(
    val version: String,
    /** ISO-8601 UTC, e.g. `2026-12-06T03:00:12Z`; the version string when the zip has no date. */
    val trainedAt: String,
    val recallImportant: Double?,
    val precisionNoise: Double?,
    val noiseRemovedShare: Double?,
    /** The threshold chosen in training, the default of the setting. */
    val modelThreshold: Double,
)

sealed interface ModelStatus {
    /** No model was imported (or its files cannot be read). */
    data object None : ModelStatus

    /** A notification is removed when p(important) <= [threshold]. The model is used only while [useModel]. */
    data class Installed(val info: ModelInfo, val useModel: Boolean, val threshold: Double) : ModelStatus
}

enum class ImportError {
    /** The file could not be read, or it is not a zip. */
    UNREADABLE,

    /** `classifier.json`, `encoder.onnx` or `tokenizer.json` is missing. */
    INCOMPLETE,

    /** Another format, text builder, embedding size or encoder input than this app has. */
    UNSUPPORTED,

    /** The encoder does not load or run on this phone. */
    ENCODER_FAILED,

    /** The phone computes something else than the laptop did for the golden notifications. */
    MISMATCH,

    /** The model could not be written to app storage (usually no space left). */
    STORAGE,
}

sealed interface ImportResult {
    data class Imported(val info: ModelInfo) : ImportResult
    data class Failed(val error: ImportError) : ImportResult
}

/** The model of Settings > Модель. A failed import or delete leaves the installed model as it was. */
interface ModelRepository {
    val status: Flow<ModelStatus>

    /** Copies, checks and installs the zip made by `export-mobile`. Resets the threshold to the new model's. */
    suspend fun importModel(uri: Uri): ImportResult

    /** False when the files could not be removed. */
    suspend fun deleteModel(): Boolean

    suspend fun setUseModel(enabled: Boolean)

    /** Clamped to [MIN_THRESHOLD]..[MAX_THRESHOLD]; null goes back to the model's own threshold. */
    suspend fun setThreshold(threshold: Double?)

    companion object {
        /** The range training chooses the threshold from (spec 4.6). */
        const val MIN_THRESHOLD = 0.02
        const val MAX_THRESHOLD = 0.30
    }
}

/** What the classifier needs to know before each notification. */
data class ModelState(
    val useModel: Boolean,
    /** Changes with every import and delete: a loaded model of another revision is stale. */
    val revision: Int,
    val thresholdOverride: Double?,
    /** Null when no model is installed. */
    val directory: File?,
)

/** The classifier's view of the repository. */
fun interface InstalledModelSource {
    suspend fun state(): ModelState
}

@Singleton
class LocalModelRepository(
    private val filesDir: File,
    private val openInput: (Uri) -> InputStream?,
    private val store: DataStore<Preferences>,
    private val encoders: TextEncoderFactory,
) : ModelRepository, InstalledModelSource {

    @Inject constructor(
        @ApplicationContext context: Context,
        store: DataStore<Preferences>,
        encoders: TextEncoderFactory,
    ) : this(context.filesDir, { context.contentResolver.openInputStream(it) }, store, encoders)

    private val modelDir = File(filesDir, "model")
    private val stagingDir = File(filesDir, "model-staging")
    private val previousDir = File(filesDir, "model-previous")

    /** One import or delete at a time. */
    private val changes = Mutex()

    override val status: Flow<ModelStatus> =
        store.data.map { statusOf(it) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    override suspend fun state(): ModelState {
        val p = store.data.first()
        return ModelState(
            useModel = p[USE_MODEL] ?: true,
            revision = p[REVISION] ?: 0,
            thresholdOverride = p[THRESHOLD],
            directory = installedDirectory(),
        )
    }

    override suspend fun setUseModel(enabled: Boolean) {
        store.edit { it[USE_MODEL] = enabled }
    }

    override suspend fun setThreshold(threshold: Double?) {
        store.edit {
            if (threshold == null || threshold.isNaN()) {
                it.remove(THRESHOLD)
            } else {
                it[THRESHOLD] = threshold.coerceIn(ModelRepository.MIN_THRESHOLD, ModelRepository.MAX_THRESHOLD)
            }
        }
    }

    override suspend fun importModel(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        changes.withLock {
            try {
                val spec = stage(uri)
                swapIn()
                newRevision()
                ImportResult.Imported(spec.info())
            } catch (e: ImportFailure) {
                AppLog.w("Model import refused: ${e.error}", e.cause)
                ImportResult.Failed(e.error)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("Model import failed", e)
                ImportResult.Failed(ImportError.STORAGE)
            } finally {
                stagingDir.deleteRecursively()
            }
        }
    }

    override suspend fun deleteModel(): Boolean = withContext(Dispatchers.IO) {
        changes.withLock {
            previousDir.deleteRecursively()
            // Renamed first, so that a half-deleted folder is never taken for a model.
            if (modelDir.exists() && !modelDir.renameTo(previousDir)) return@withLock false
            val deleted = previousDir.deleteRecursively()
            newRevision()
            deleted
        }
    }

    private suspend fun newRevision() {
        store.edit {
            it[REVISION] = (it[REVISION] ?: 0) + 1
            it.remove(THRESHOLD)
        }
    }

    private fun installedDirectory(): File? =
        modelDir.takeIf { directory -> REQUIRED_FILES.all { File(directory, it).isFile } }

    private fun statusOf(p: Preferences): ModelStatus {
        val directory = installedDirectory() ?: return ModelStatus.None
        val spec = try {
            readClassifier(directory)
        } catch (e: Exception) {
            AppLog.w("Installed model cannot be read", e)
            return ModelStatus.None
        }
        if (!spec.isSupported()) return ModelStatus.None
        return ModelStatus.Installed(spec.info(), p[USE_MODEL] ?: true, p[THRESHOLD] ?: spec.threshold)
    }

    private fun ClassifierSpec.info() = ModelInfo(
        version = modelVersion,
        trainedAt = trainedAt ?: modelVersion,
        recallImportant = metrics.recallImportant,
        precisionNoise = metrics.precisionNoise,
        noiseRemovedShare = metrics.noiseRemovedShare,
        modelThreshold = threshold,
    )

    private class ImportFailure(val error: ImportError, cause: Throwable? = null) : Exception(cause)

    /** Unzips into [stagingDir] and checks everything there, before the installed model is touched. */
    private fun stage(uri: Uri): ClassifierSpec {
        stagingDir.deleteRecursively()
        if (!stagingDir.mkdirs()) throw ImportFailure(ImportError.STORAGE)
        unzip(uri)
        if (REQUIRED_FILES.any { File(stagingDir, it).length() == 0L }) {
            throw ImportFailure(ImportError.INCOMPLETE)
        }
        val spec = try {
            readClassifier(stagingDir)
        } catch (e: Exception) {
            throw ImportFailure(ImportError.UNSUPPORTED, e)
        }
        if (!spec.isSupported()) throw ImportFailure(ImportError.UNSUPPORTED)
        check(spec)
        return spec
    }

    /** Only the known names are written, so no entry can leave [stagingDir]. */
    private fun unzip(uri: Uri) {
        val names = REQUIRED_FILES + ModelFileNames.GOLDEN
        var left = MAX_UNPACKED_BYTES
        var entries = 0
        try {
            val input = openInput(uri) ?: throw ImportFailure(ImportError.UNREADABLE)
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries++
                    if (entry.name !in names) continue
                    File(stagingDir, entry.name).outputStream().use { left -= copy(zip, it, left) }
                }
            }
        } catch (e: ImportFailure) {
            throw e
        } catch (e: StorageFailure) {
            throw ImportFailure(ImportError.STORAGE, e)
        } catch (e: Exception) {
            throw ImportFailure(ImportError.UNREADABLE, e)
        }
        if (entries == 0) throw ImportFailure(ImportError.UNREADABLE)
    }

    private class StorageFailure(cause: IOException) : IOException(cause)

    /** Keeps a failed write (no space) apart from a failed read; refuses more than [limit] bytes. */
    private fun copy(from: InputStream, to: OutputStream, limit: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = from.read(buffer)
            if (read < 0) return total
            total += read
            if (total > limit) throw ImportFailure(ImportError.UNSUPPORTED)
            try {
                to.write(buffer, 0, read)
            } catch (e: IOException) {
                throw StorageFailure(e)
            }
        }
    }

    /**
     * The golden notifications must give the same text and token ids, and the encoder an embedding close to the
     * laptop's. Scores are not compared: INT8 arithmetic differs slightly between a PC and a phone.
     */
    private fun check(spec: ClassifierSpec) {
        val goldenFile = File(stagingDir, ModelFileNames.GOLDEN)
        val golden = try {
            if (goldenFile.isFile) modelJson.decodeFromString<GoldenFile>(goldenFile.readText()).items else emptyList()
        } catch (e: Exception) {
            throw ImportFailure(ImportError.UNSUPPORTED, e)
        }
        if (golden.any { it.item.build() != it.builtText }) throw ImportFailure(ImportError.MISMATCH)

        val outputs = try {
            val encoderFile = File(stagingDir, ModelFileNames.ENCODER)
            encoders.create(encoderFile, File(stagingDir, ModelFileNames.TOKENIZER)).use { encoder ->
                if (golden.any { it.inputIds != null && it.inputIds != encoder.tokenIds(it.builtText).toList() }) {
                    throw ImportFailure(ImportError.MISMATCH)
                }
                val probes = golden.ifEmpty { listOf(null) }
                probes.map { it to encoder.embed(it?.builtText ?: PROBE_TEXT) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ImportFailure) {
            throw e
        } catch (e: Throwable) {
            // UnsatisfiedLinkError and OutOfMemoryError are not Exceptions.
            throw ImportFailure(ImportError.ENCODER_FAILED, e)
        }
        for ((entry, output) in outputs) {
            if (output.size != EMBEDDING_DIM || output.any { !it.isFinite() }) {
                throw ImportFailure(ImportError.UNSUPPORTED)
            }
            val expected = entry?.embedding ?: continue
            if (expected.size != output.size || cosine(expected, output) < MIN_GOLDEN_COSINE) {
                throw ImportFailure(ImportError.MISMATCH)
            }
        }
    }

    private fun cosine(a: List<Float>, b: FloatArray): Double {
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in b.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        return dot / sqrt(normA * normB).coerceAtLeast(1e-12)
    }

    private fun swapIn() {
        previousDir.deleteRecursively()
        if (modelDir.exists() && !modelDir.renameTo(previousDir)) throw ImportFailure(ImportError.STORAGE)
        if (!stagingDir.renameTo(modelDir)) {
            previousDir.renameTo(modelDir)
            throw ImportFailure(ImportError.STORAGE)
        }
        previousDir.deleteRecursively()
    }

    companion object {
        const val MIN_GOLDEN_COSINE = 0.98
        private val REQUIRED_FILES =
            setOf(ModelFileNames.CLASSIFIER, ModelFileNames.ENCODER, ModelFileNames.TOKENIZER)
        private const val MAX_UNPACKED_BYTES = 800L * 1024 * 1024
        private const val PROBE_TEXT = "query: [app: NotiFilter] [cat: none] [channel: none] . "

        // The settings DataStore matches keys by name: `model_*` already belongs to the server settings.
        private val USE_MODEL = booleanPreferencesKey("local_model_use")
        private val THRESHOLD = doublePreferencesKey("local_model_threshold")
        private val REVISION = intPreferencesKey("local_model_revision")
    }
}
