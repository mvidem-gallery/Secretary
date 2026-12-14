package com.notifilter.classify

import com.notifilter.anonymize.AnonymizedText
import com.notifilter.anonymize.LayeredAnonymizer
import com.notifilter.data.log.AppLog
import com.notifilter.data.model.ClassifierSpec
import com.notifilter.data.model.InstalledModelSource
import com.notifilter.data.model.ModelFileNames
import com.notifilter.data.model.ModelState
import com.notifilter.data.model.TextEncoder
import com.notifilter.data.model.TextEncoderFactory
import com.notifilter.data.model.readClassifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/** Thrown by a model classifier that has no answer: [CompositeClassifier] keeps what the rules said. */
class NoModelException(cause: Throwable? = null) : Exception("No model answer", cause)

/**
 * The imported model, run on the phone. It gets the same anonymized fields the dataset records, so it sees what it
 * was trained on. The model is loaded on the first use and kept until another one is imported or it is switched off;
 * a model that does not load is not tried again until the next import.
 */
@Singleton
class OnDeviceClassifier(
    private val models: InstalledModelSource,
    private val encoders: TextEncoderFactory,
    private val dispatcher: CoroutineDispatcher,
) : Classifier {

    @Inject constructor(models: InstalledModelSource, encoders: TextEncoderFactory) :
        this(models, encoders, Dispatchers.Default)

    private class Loaded(val revision: Int, val spec: ClassifierSpec, val encoder: TextEncoder)

    private val lock = Mutex()
    private var loaded: Loaded? = null
    private var brokenRevision: Int? = null

    /** Whether there is a model to ask. Also frees a loaded model that was switched off or replaced. */
    suspend fun isEnabled(): Boolean = withContext(dispatcher) {
        lock.withLock {
            val state = readState() ?: return@withLock false
            val enabled = state.useModel && state.directory != null && state.revision != brokenRevision
            if (!enabled || loaded?.revision != state.revision) unload()
            enabled
        }
    }

    /** Null when the settings cannot be read, which leaves the rules in charge like a missing model. */
    private suspend fun readState(): ModelState? = try {
        models.state()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w("Model settings cannot be read", e)
        null
    }

    override suspend fun classify(input: NotificationInput, anon: AnonymizedText): Decision =
        withContext(dispatcher) {
            lock.withLock {
                val state = readState() ?: throw NoModelException()
                val model = load(state)
                try {
                    val text = TextBuilder.build(
                        app = input.packageName,
                        appLabel = input.appLabel,
                        category = input.category?.lowercase(),
                        channel = LayeredAnonymizer.safeChannel(input.channelId),
                        title = anon.title,
                        text = anon.text,
                    )
                    val p = model.spec.pImportant(model.encoder.embed(text))
                    check(!p.isNaN()) { "the model returned no number" }
                    decide(p, state.thresholdOverride ?: model.spec.threshold)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    AppLog.w("Model inference failed", e)
                    throw NoModelException(e)
                }
            }
        }

    /** Errors such as a missing native library or no memory count as "no model" too. */
    private fun load(state: ModelState): Loaded {
        loaded?.takeIf { it.revision == state.revision && state.useModel }?.let { return it }
        unload()
        val directory = state.directory
        if (!state.useModel || directory == null || state.revision == brokenRevision) throw NoModelException()
        try {
            val spec = readClassifier(directory)
            check(spec.isSupported()) { "unsupported model" }
            val encoder = encoders.create(
                File(directory, ModelFileNames.ENCODER),
                File(directory, ModelFileNames.TOKENIZER),
            )
            return Loaded(state.revision, spec, encoder).also { loaded = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.w("Model cannot be loaded", e)
            brokenRevision = state.revision
            throw NoModelException(e)
        }
    }

    private fun unload() {
        val old = loaded ?: return
        loaded = null
        try {
            old.encoder.close()
        } catch (e: Exception) {
            AppLog.w("Closing the model failed", e)
        }
    }

    companion object {
        /** Spec 4.6: a notification is removed when `p_important <= threshold`. */
        fun decide(pImportant: Double, threshold: Double): Decision {
            val remove = pImportant <= threshold
            val percent = ((if (remove) 1.0 - pImportant else pImportant) * 100).roundToInt()
            return Decision(
                action = if (remove) Action.REMOVE else Action.KEEP,
                pImportant = pImportant.toFloat(),
                reason = if (remove) "Модель: $percent% шум" else "Модель: $percent% важливо",
                source = DecisionSource.MODEL,
                confident = true,
            )
        }
    }
}
