package com.notifilter.classify

import android.util.JsonReader
import android.util.JsonToken
import java.io.File
import java.io.Reader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/**
 * The tokenizer of multilingual-e5-small, read from its `tokenizer.json`, giving the ids of the Python `tokenizers`
 * library that training uses: added tokens, the SentencePiece "precompiled" normalizer, a split on whitespace with
 * the `▁` marker, the most probable segmentation of each word (unigram model), and `<s> … </s>`.
 */
class XlmRobertaTokenizer private constructor(
    private val vocabulary: HashMap<String, Int>,
    private val scores: DoubleArray,
    private val unknownId: Int,
    private val maskId: Int?,
    charsmap: ByteArray?,
) {
    private val longestPiece = vocabulary.keys.maxOf { it.codePointCount(0, it.length) }
    private val unknownScore = scores.min() - 10.0
    private val normalizer = charsmap?.let(::Charsmap)

    fun encode(text: String, maxTokens: Int = MAX_TOKENS): LongArray {
        val ids = ArrayList<Int>()
        var from = 0
        for (match in ADDED.findAll(text)) {
            var before = text.substring(from, match.range.first)
            if (match.value == MASK) before = before.trimEnd()
            encodePart(before, ids)
            (if (match.value == MASK) maskId else vocabulary[match.value])?.let(ids::add)
            from = match.range.last + 1
        }
        encodePart(text.substring(from), ids)
        val body = minOf(ids.size, maxTokens - 2)
        return LongArray(body + 2) {
            when (it) {
                0 -> BOS
                body + 1 -> EOS
                else -> ids[it - 1].toLong()
            }
        }
    }

    private fun encodePart(part: String, ids: MutableList<Int>) {
        val normalized = normalizer?.apply(part) ?: part
        var start = 0
        for (i in 0..normalized.length) {
            val space = i == normalized.length || isSpace(normalized[i])
            // A marker already in the text starts a new word as well.
            if (space || normalized[i] == MARKER) {
                if (i > start) {
                    val word = normalized.substring(start, i)
                    encodeWord(if (word[0] == MARKER) word else "$MARKER$word", ids)
                }
                start = if (space) i + 1 else i
            }
        }
    }

    /** Viterbi over code points. A character no piece covers is unknown; neighbouring unknowns become one. */
    private fun encodeWord(word: String, ids: MutableList<Int>) {
        val offsets = ArrayList<Int>()
        var at = 0
        while (at < word.length) {
            offsets.add(at)
            at += Character.charCount(word.codePointAt(at))
        }
        offsets.add(word.length)
        val n = offsets.size - 1
        val best = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val previous = IntArray(n + 1) { -1 }
        val token = IntArray(n + 1)
        best[0] = 0.0
        fun offer(from: Int, to: Int, id: Int, score: Double) {
            if (previous[to] < 0 || best[from] + score > best[to]) {
                best[to] = best[from] + score
                previous[to] = from
                token[to] = id
            }
        }
        for (start in 0 until n) {
            var single = false
            for (end in start + 1..minOf(n, start + longestPiece)) {
                val id = vocabulary[word.substring(offsets[start], offsets[end])] ?: continue
                offer(start, end, id, scores[id])
                if (end == start + 1) single = true
            }
            if (!single) offer(start, start + 1, unknownId, unknownScore)
        }
        val reversed = ArrayList<Int>()
        var end = n
        while (end > 0) {
            if (token[end] != unknownId || reversed.lastOrNull() != unknownId) reversed.add(token[end])
            end = previous[end]
        }
        ids.addAll(reversed.asReversed())
    }

    /** `precompiled_charsmap`: a double-array trie (Darts) over UTF-8 bytes and the NUL-terminated replacements. */
    private class Charsmap(bytes: ByteArray) {
        private val trie: IntArray
        private val replacements: ByteArray

        init {
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val size = buffer.getInt()
            trie = IntArray(size / 4) { buffer.getInt() }
            replacements = bytes.copyOfRange(4 + size, bytes.size)
        }

        /** Like `tokenizers`: a short grapheme is looked up as a whole, otherwise character by character. */
        fun apply(text: String): String {
            val out = StringBuilder(text.length)
            var start = 0
            while (start < text.length) {
                val end = graphemeEnd(text, start)
                val whole = replacement(text.substring(start, end))
                if (whole != null) {
                    out.append(whole)
                } else {
                    var i = start
                    while (i < end) {
                        val next = i + Character.charCount(text.codePointAt(i))
                        val part = text.substring(i, next)
                        out.append(replacement(part) ?: part)
                        i = next
                    }
                }
                start = end
            }
            return out.toString()
        }

        private fun graphemeEnd(text: String, start: Int): Int {
            if (text.startsWith("\r\n", start)) return start + 2
            var end = start + Character.charCount(text.codePointAt(start))
            if (Character.isISOControl(text[start])) return end
            while (end < text.length) {
                val next = text.codePointAt(end)
                val type = Character.getType(next).toByte()
                val extends = type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK ||
                    type == Character.COMBINING_SPACING_MARK || next == 0x200C || next == 0x200D
                if (!extends) break
                end += Character.charCount(next)
            }
            return end
        }

        /** The replacement of the shortest trie key that [part] starts with, if [part] is under 6 bytes. */
        private fun replacement(part: String): String? {
            val key = part.toByteArray(Charsets.UTF_8)
            if (key.size >= 6) return null
            var position = offset(trie[0])
            for (byte in key) {
                val c = byte.toInt() and 0xFF
                position = position xor c
                val unit = trie.getOrNull(position) ?: return null
                if ((unit and (Int.MIN_VALUE or 0xFF)) != c) return null
                position = position xor offset(unit)
                if ((unit ushr 8) and 1 == 1) {
                    val from = trie[position] and Int.MAX_VALUE
                    var to = from
                    while (replacements[to] != 0.toByte()) to++
                    return String(replacements, from, to - from, Charsets.UTF_8)
                }
            }
            return null
        }

        private fun offset(unit: Int): Int = (unit ushr 10) shl ((unit and (1 shl 9)) ushr 6)
    }

    companion object {
        const val MAX_TOKENS = 512
        private const val BOS = 0L
        private const val EOS = 2L
        private const val MARKER = '▁'
        private const val MASK = "<mask>"
        private val ADDED = Regex("<s>|</s>|<pad>|<unk>|<mask>")

        /** Unicode `White_Space`, what `tokenizers` splits on. */
        private fun isSpace(c: Char): Boolean = when (c.code) {
            in 0x09..0x0D, 0x20, 0x85, 0xA0, 0x1680, in 0x2000..0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000 -> true
            else -> false
        }

        fun load(file: File): XlmRobertaTokenizer = file.bufferedReader(Charsets.UTF_8).use(::load)

        /** Streamed: the real file has 250 000 vocabulary entries. Throws when it is not such a tokenizer. */
        fun load(source: Reader): XlmRobertaTokenizer {
            val vocabulary = HashMap<String, Int>()
            val scores = ArrayList<Double>()
            var unknownId = -1
            var maskId: Int? = null
            var charsmap: ByteArray? = null

            /** `<mask>` need not be in the vocabulary: its id is given here. */
            fun readAddedToken(json: JsonReader) {
                var id: Int? = null
                var content: String? = null
                json.beginObject()
                while (json.hasNext()) {
                    when (json.nextName()) {
                        "id" -> id = json.nextInt()
                        "content" -> content = json.nextString()
                        else -> json.skipValue()
                    }
                }
                json.endObject()
                if (content == MASK) maskId = id
            }

            fun readNormalizer(json: JsonReader) {
                if (json.peek() == JsonToken.NULL) return json.nextNull()
                json.beginObject()
                while (json.hasNext()) {
                    when (json.nextName()) {
                        "precompiled_charsmap" ->
                            if (json.peek() == JsonToken.NULL) json.nextNull()
                            else charsmap = Base64.getDecoder().decode(json.nextString())
                        "normalizers" -> {
                            json.beginArray()
                            while (json.hasNext()) readNormalizer(json)
                            json.endArray()
                        }
                        else -> json.skipValue()
                    }
                }
                json.endObject()
            }

            fun readModel(json: JsonReader) {
                json.beginObject()
                while (json.hasNext()) {
                    when (json.nextName()) {
                        "unk_id" -> unknownId = json.nextInt()
                        "vocab" -> {
                            json.beginArray()
                            while (json.hasNext()) {
                                json.beginArray()
                                vocabulary[json.nextString()] = scores.size
                                scores.add(json.nextDouble())
                                json.endArray()
                            }
                            json.endArray()
                        }
                        else -> json.skipValue()
                    }
                }
                json.endObject()
            }

            JsonReader(source).use { json ->
                json.beginObject()
                while (json.hasNext()) {
                    when (json.nextName()) {
                        "normalizer" -> readNormalizer(json)
                        "model" -> readModel(json)
                        "added_tokens" -> {
                            json.beginArray()
                            while (json.hasNext()) readAddedToken(json)
                            json.endArray()
                        }
                        else -> json.skipValue()
                    }
                }
                json.endObject()
            }
            require(vocabulary.isNotEmpty() && unknownId in scores.indices) { "not a unigram tokenizer" }
            return XlmRobertaTokenizer(vocabulary, scores.toDoubleArray(), unknownId, maskId, charsmap)
        }
    }
}
