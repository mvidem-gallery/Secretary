package com.notifilter.data.model

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Stands in for ONNX Runtime. The "model file" holds the value of the first embedding number; the second depends on
 * the text, so different texts give different embeddings.
 */
class FakeEncoders : TextEncoderFactory {
    var created = 0
    var closed = 0
    var failToCreate: Throwable? = null
    var failToEmbed: Throwable? = null
    val texts = mutableListOf<String>()

    override fun create(modelFile: File, tokenizerFile: File): TextEncoder {
        failToCreate?.let { throw it }
        created++
        val first = modelFile.readText().toFloat()
        return object : TextEncoder {
            override fun tokenIds(text: String) = longArrayOf(0, text.length.toLong(), 2)

            override fun embed(text: String): FloatArray {
                failToEmbed?.let { throw it }
                texts += text
                return embedding(first, text)
            }

            override fun close() {
                closed++
            }
        }
    }

    companion object {
        fun embedding(first: Float, text: String) = FloatArray(EMBEDDING_DIM).also {
            it[0] = first
            it[1] = (text.length % 7) / 100f
        }
    }
}

/**
 * A zip as `export-mobile` writes it. The classifier's score is `sigmoid(10 * embedding[0])`, so [first] = 1 means
 * important and -1 means noise.
 */
object ModelZip {
    fun classifier(
        version: String = "2026-12-14T10-00Z",
        dim: Int = EMBEDDING_DIM,
        format: Int = 1,
        textBuilder: String = "v1",
        encoderInput: String = "ids",
        threshold: Double = 0.15,
    ): String {
        val weights = List(dim) { if (it == 0) 10.0 else 0.0 }.joinToString(",")
        return """{"format":$format,"model_version":"$version","trained_at":"2026-12-14T10:00:00Z",
            "embedding_model":"intfloat/multilingual-e5-small","text_builder":"$textBuilder",
            "encoder_input":"$encoderInput","threshold":$threshold,"weights":[$weights],"bias":0.0,
            "calibration":null,
            "metrics":{"recall_important":0.99,"precision_noise":0.9,"noise_removed_share":0.5}}"""
    }

    private const val BUILT = "query: [app: Shop] [cat: promo] [channel: none] Sale. Today"

    fun golden(first: Float, builtText: String = BUILT): String {
        val embedding = FakeEncoders.embedding(first, builtText).joinToString(",")
        return """{"format":1,"items":[{"item":{"app":"com.example.shop","app_label":"Shop","category":"promo",
            "channel":null,"title":"Sale","text":"Today"},"built_text":"$builtText",
            "embedding":[$embedding],"input_ids":[0,${builtText.length},2],"p_important":0.5}]}"""
    }

    fun write(
        file: File,
        first: Float = -1f,
        classifier: String? = classifier(),
        golden: String? = golden(first),
        encoder: String? = first.toString(),
        tokenizer: String? = "{}",
        extra: Map<String, String> = emptyMap(),
    ): File {
        val entries = buildMap {
            classifier?.let { put(ModelFileNames.CLASSIFIER, it) }
            encoder?.let { put(ModelFileNames.ENCODER, it) }
            golden?.let { put(ModelFileNames.GOLDEN, it) }
            tokenizer?.let { put(ModelFileNames.TOKENIZER, it) }
            putAll(extra)
        }
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }
}
