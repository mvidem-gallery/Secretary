package com.notifilter.data.model

import com.notifilter.classify.TextBuilder
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.exp

/** Embedding size of multilingual-e5-small, the only model the app accepts. */
const val EMBEDDING_DIM = 384

/** `classifier.json` of the zip made by `export-mobile` (server/README.md). */
@Serializable
data class ClassifierSpec(
    val format: Int,
    @SerialName("model_version") val modelVersion: String,
    @SerialName("trained_at") val trainedAt: String? = null,
    @SerialName("text_builder") val textBuilder: String,
    @SerialName("encoder_input") val encoderInput: String,
    val threshold: Double,
    val weights: List<Double>,
    val bias: Double,
    val calibration: Calibration? = null,
    val metrics: Metrics = Metrics(),
) {
    @Serializable
    data class Calibration(val a: Double, val b: Double)

    @Serializable
    data class Metrics(
        @SerialName("recall_important") val recallImportant: Double? = null,
        @SerialName("precision_noise") val precisionNoise: Double? = null,
        @SerialName("noise_removed_share") val noiseRemovedShare: Double? = null,
    )

    /**
     * sklearn's `predict_proba`: with `f = dot(weights, embedding) + bias`, `p = 1 / (1 + exp(a * f + b))` when
     * calibrated and `1 / (1 + exp(-f))` when not.
     */
    fun pImportant(embedding: FloatArray): Double {
        require(embedding.size == weights.size) { "embedding has ${embedding.size} numbers, not ${weights.size}" }
        var f = bias
        for (i in embedding.indices) f += weights[i] * embedding[i]
        val exponent = calibration?.let { it.a * f + it.b } ?: -f
        return 1.0 / (1.0 + exp(exponent))
    }

    /** Whether this app can run the model. */
    fun isSupported(): Boolean =
        format == FORMAT &&
            textBuilder == TextBuilder.VERSION &&
            encoderInput == IDS_INPUT &&
            weights.size == EMBEDDING_DIM &&
            weights.all { it.isFinite() } &&
            bias.isFinite() &&
            (calibration == null || (calibration.a.isFinite() && calibration.b.isFinite())) &&
            threshold in 0.0..1.0

    companion object {
        const val FORMAT = 1
        const val IDS_INPUT = "ids"
    }
}

/** `golden.json`: synthetic notifications with what the laptop got for them. */
@Serializable
data class GoldenFile(val items: List<Entry>) {
    @Serializable
    data class Entry(
        val item: Item,
        @SerialName("built_text") val builtText: String,
        /** Null when the zip was made without the real encoder (tests only). */
        val embedding: List<Float>? = null,
        /** The ids training's tokenizer gives for [builtText]. */
        @SerialName("input_ids") val inputIds: List<Long>? = null,
        @SerialName("p_important") val pImportant: Double,
    )

    @Serializable
    data class Item(
        val app: String,
        @SerialName("app_label") val appLabel: String? = null,
        val category: String? = null,
        val channel: String? = null,
        val title: String? = null,
        val text: String? = null,
    ) {
        fun build() = TextBuilder.build(app, appLabel, category, channel, title, text)
    }
}

/** File names inside the zip and inside `files/model/`. */
object ModelFileNames {
    const val CLASSIFIER = "classifier.json"
    const val ENCODER = "encoder.onnx"
    const val TOKENIZER = "tokenizer.json"
    const val GOLDEN = "golden.json"
}

internal val modelJson = Json { ignoreUnknownKeys = true }

internal fun readClassifier(directory: File): ClassifierSpec =
    modelJson.decodeFromString(File(directory, ModelFileNames.CLASSIFIER).readText(Charsets.UTF_8))
