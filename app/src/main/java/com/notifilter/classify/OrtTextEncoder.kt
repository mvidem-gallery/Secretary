package com.notifilter.classify

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.notifilter.data.model.TextEncoder
import com.notifilter.data.model.TextEncoderFactory
import java.io.File
import java.nio.LongBuffer
import javax.inject.Inject

/**
 * `encoder.onnx` on ONNX Runtime: the ids of [XlmRobertaTokenizer] in, the embedding out. The native library is
 * loaded on the first [create], not before.
 */
class OrtTextEncoderFactory @Inject constructor() : TextEncoderFactory {

    override fun create(modelFile: File, tokenizerFile: File): TextEncoder {
        val tokenizer = XlmRobertaTokenizer.load(tokenizerFile)
        val environment = OrtEnvironment.getEnvironment()
        val session = OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(THREADS)
            environment.createSession(modelFile.absolutePath, options)
        }
        return object : TextEncoder {
            override fun tokenIds(text: String): LongArray = tokenizer.encode(text)

            override fun embed(text: String): FloatArray {
                val ids = tokenIds(text)
                val shape = longArrayOf(1, ids.size.toLong())
                return OnnxTensor.createTensor(environment, LongBuffer.wrap(ids), shape).use { input ->
                    val ones = LongBuffer.wrap(LongArray(ids.size) { 1L })
                    OnnxTensor.createTensor(environment, ones, shape).use { mask ->
                        session.run(mapOf("input_ids" to input, "attention_mask" to mask), setOf(OUTPUT)).use {
                            val buffer = (it.get(0) as OnnxTensor).floatBuffer
                            FloatArray(buffer.remaining()).also { values -> buffer.get(values) }
                        }
                    }
                }
            }

            override fun close() = session.close()
        }
    }

    private companion object {
        const val OUTPUT = "embedding"
        const val THREADS = 2
    }
}
