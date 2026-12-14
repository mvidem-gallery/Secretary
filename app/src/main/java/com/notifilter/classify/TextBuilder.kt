package com.notifilter.classify

/**
 * The text the embedding model sees: a port of `build_text` in `server/notifilter_ml/features.py`, which training
 * uses. Both are checked against `server/tests/fixtures/build_text_cases.json`; change them together and raise
 * [TextBuilder.VERSION].
 */
object TextBuilder {
    /** `TEXT_BUILDER_VERSION` of the Python side. A model made with another version is not used. */
    const val VERSION = "v1"

    fun build(app: String, appLabel: String?, category: String?, channel: String?, title: String?, text: String?): String {
        val label = appLabel.orIfEmpty(app)
        val cat = category.orIfEmpty("none")
        val ch = channel.orIfEmpty("none")
        return "query: [app: $label] [cat: $cat] [channel: $ch] ${strip(title)}. ${strip(text)}"
    }

    private fun String?.orIfEmpty(other: String) = if (isNullOrEmpty()) other else this

    /**
     * Python's `str.strip()`. Kotlin's `trim()` differs: it keeps the non-breaking spaces (U+00A0, U+2007, U+202F)
     * and U+0085, which Python removes.
     */
    private fun strip(value: String?): String = value.orEmpty().trim { isPythonSpace(it) }

    private fun isPythonSpace(c: Char): Boolean = when (c.code) {
        in 0x09..0x0D, in 0x1C..0x20, 0x85, 0xA0, 0x1680, in 0x2000..0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000 ->
            true
        else -> false
    }
}
