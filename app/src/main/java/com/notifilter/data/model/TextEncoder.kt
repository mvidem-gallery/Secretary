package com.notifilter.data.model

import java.io.File

/** A loaded `encoder.onnx`. Calls are slow and blocking: use a background dispatcher. */
interface TextEncoder : AutoCloseable {
    /** The token ids the model gets for [text], special tokens included. */
    fun tokenIds(text: String): LongArray

    /** The embedding of a [com.notifilter.classify.TextBuilder] string. */
    fun embed(text: String): FloatArray
}

/** Loads an encoder and its tokenizer. Throws when a file or the native runtime cannot be used on this phone. */
fun interface TextEncoderFactory {
    fun create(modelFile: File, tokenizerFile: File): TextEncoder
}
