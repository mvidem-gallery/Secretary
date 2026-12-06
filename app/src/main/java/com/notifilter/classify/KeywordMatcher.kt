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

    private val CODE_WORDS = "(код|code|otp|pin|парол|password|verif|підтверд|confirm)"
    private val CODE_PATTERN = Regex(
        "(?i)($CODE_WORDS\\D{0,40}\\b\\d{4,8}\\b|\\b\\d{4,8}\\b\\D{0,40}$CODE_WORDS)",
    )

    /** A 4-8 digit number next to a "code"-like word, in either order. */
    fun looksLikeConfirmationCode(text: String): Boolean = CODE_PATTERN.containsMatchIn(text)
}
