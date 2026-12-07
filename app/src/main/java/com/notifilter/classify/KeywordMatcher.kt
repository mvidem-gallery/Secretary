package com.notifilter.classify

/**
 * Case-insensitive stem matching (spec 5.2): a stem matches at the start of a word, so "знижк" hits
 * "Знижки" but "sale" does not hit "wholesale". Stems containing a non-letter (like "%") match anywhere.
 */
object KeywordMatcher {
    fun firstMatch(text: String, stems: List<String>): String? {
        val lower = text.lowercase()
        return stems.firstOrNull { stem -> stem.isNotBlank() && matches(lower, stem.lowercase()) }
    }

    private fun matches(lowerText: String, stem: String): Boolean {
        val anywhere = !stem.all { it.isLetterOrDigit() }
        var from = 0
        while (true) {
            val i = lowerText.indexOf(stem, from)
            if (i < 0) return false
            if (anywhere || i == 0 || !lowerText[i - 1].isLetterOrDigit()) return true
            from = i + 1
        }
    }

    // The word must start a word, so "промокод" and "Shopping" are not read as "код" and "pin".
    private const val CODE_WORDS =
        "(?<!\\p{L})(?:код|code|passcode|otp|pin|пінкод|парол|password|verif|підтверд|confirm)"

    /** 4-8 digits, or the "123-456" / "123 456" form. */
    private const val CODE_NUMBER = "\\b(?:\\d{4,8}|\\d{3}[- ]\\d{3})\\b"
    private val CODE_PATTERN = Regex(
        "$CODE_WORDS\\D{0,40}$CODE_NUMBER|$CODE_NUMBER\\D{0,40}$CODE_WORDS",
        RegexOption.IGNORE_CASE,
    )

    /** A code-sized number next to a "code"-like word, in either order. */
    fun looksLikeConfirmationCode(text: String): Boolean = CODE_PATTERN.containsMatchIn(text)
}
